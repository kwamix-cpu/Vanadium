package com.vanadium.mixin.client.backend;

import com.vanadium.mixin.ClientMixinIntrospection;
import com.vanadium.render.backend.InternalRenderPass;
import com.vanadium.render.backend.RenderPassDescriptorReuseAccess;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDeviceBackend;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.systems.RenderPassDescriptor;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Supplier;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Eliminates per-render-pass {@link RenderPassDescriptor}, {@code ArrayList}, {@code Object[1]},
 * color/depth {@link RenderPassDescriptor.Attachment}, and {@link RenderPass.RenderArea}
 * allocations in MC 26.2 {@link CommandEncoder}'s single-color-attachment {@code createRenderPass}
 * overloads (used by {@code GuiRenderer}, {@code LevelRenderer}, particle, shadow, and post passes
 * across both Vulkan and OpenGL — ~3.5–5 MB/6 s saved).
 *
 * <p>Safe because {@link CommandEncoder#isInRenderPass} enforces strictly non-overlapping passes,
 * backends consume the descriptor synchronously inside {@code createRenderPass(RenderPassDescriptor)},
 * and {@link RenderPass} never reads {@code colorAttachments} after {@code close()} clears
 * {@code isInRenderPass}.
 */
@Mixin(value = CommandEncoder.class, priority = 500)
abstract class CommandEncoderRenderPassFastMixin {
	@Shadow
	private boolean isInRenderPass;

	@Shadow
	public abstract RenderPass createRenderPass(RenderPassDescriptor descriptor);

	@Unique
	private RenderPass.RenderArea vanadium$cachedFullArea;
	@Unique
	private RenderPassDescriptor.Attachment<Optional<Vector4fc>> vanadium$cachedColorAttachment;
	@Unique
	private RenderPassDescriptor.Attachment<OptionalDouble> vanadium$cachedDepthAttachment;
	@Unique
	private RenderPassDescriptor vanadium$reusableDescriptor;

	/** First finish callback vanilla built for this encoder; every later one is equivalent. */
	@Unique
	private Runnable vanadium$onFinish;
	@Unique private static volatile int vanadium$internalPassClean = -1;
	@Unique private RenderPass vanadium$internalPass;

	@Unique
	private static boolean vanadium$isInternalPassClean() {
		int clean = vanadium$internalPassClean;
		if (clean < 0) {
			clean = !ClientMixinIntrospection.hasForeignMixins(RenderPass.class)
				&& !ClientMixinIntrospection.hasForeignMixins(CommandEncoder.class) ? 1 : 0;
			vanadium$internalPassClean = clean;
		}
		return clean == 1;
	}

	/**
	 * Vanilla builds a {@code this::...} finish callback for every pass. It only captures this
	 * encoder, so the first one serves every later pass and the per-call lambda never escapes.
	 */
	@Redirect(
		method = "createRenderPass(Lcom/mojang/blaze3d/systems/RenderPassDescriptor;)Lcom/mojang/blaze3d/systems/RenderPass;",
		at = @At(value = "NEW", target = "com/mojang/blaze3d/systems/RenderPass")
	)
	private RenderPass vanadium$newPassWithSharedCallback(
		RenderPassBackend backend,
		GpuDeviceBackend device,
		List<RenderPassDescriptor.Attachment<Optional<Vector4fc>>> colorAttachments,
		Runnable onFinish,
		RenderPass.RenderArea renderArea,
		RenderPassDescriptor descriptor
	) {
		Runnable finish = this.vanadium$onFinish;
		if (finish == null) {
			this.vanadium$onFinish = finish = onFinish;
		}
		// Public passes must stay closed forever, even when the backend is reused.
		// The private descriptor keeps its one attachment list for this encoder's lifetime.
		boolean internal = descriptor == vanadium$reusableDescriptor
			&& descriptor.label() instanceof InternalRenderPass.Label
			&& vanadium$isInternalPassClean();
		if (internal && vanadium$internalPass instanceof InternalRenderPass cached
				&& cached.vanadium$reopen(backend, renderArea)) {
			return vanadium$internalPass;
		}
		RenderPass pass = new RenderPass(backend, device, colorAttachments, finish, renderArea);
		if (internal) vanadium$internalPass = pass;
		return pass;
	}

	@Redirect(
		method = "createRenderPass(Ljava/util/function/Supplier;Lcom/mojang/blaze3d/textures/GpuTextureView;Ljava/util/Optional;Lcom/mojang/blaze3d/textures/GpuTextureView;Ljava/util/OptionalDouble;)Lcom/mojang/blaze3d/systems/RenderPass;",
		at = @At(value = "NEW", target = "(IIII)Lcom/mojang/blaze3d/systems/RenderPass$RenderArea;")
	)
	private RenderPass.RenderArea vanadium$reuseFullRenderArea(int x, int y, int width, int height) {
		if (x == 0 && y == 0 && RenderSystem.isOnRenderThread()) {
			RenderPass.RenderArea cached = this.vanadium$cachedFullArea;
			if (cached != null && cached.width() == width && cached.height() == height) {
				return cached;
			}
			RenderPass.RenderArea fresh = new RenderPass.RenderArea(0, 0, width, height);
			this.vanadium$cachedFullArea = fresh;
			return fresh;
		}
		return new RenderPass.RenderArea(x, y, width, height);
	}

	/**
	 * @author Vanadium
	 * @reason Reuses one encoder-private {@link RenderPassDescriptor} and caches identical
	 *         color/depth {@link RenderPassDescriptor.Attachment} records across sequential
	 *         render-thread passes while preserving vanilla error behavior when a pass is already open.
	 */
	@Overwrite
	public RenderPass createRenderPass(
		Supplier<String> label,
		GpuTextureView colorTexture,
		Optional<Vector4fc> clearColor,
		@Nullable GpuTextureView depthTexture,
		OptionalDouble clearDepth,
		RenderPass.RenderArea renderArea
	) {
		if (!this.isInRenderPass && RenderSystem.isOnRenderThread()) {
			RenderPassDescriptor desc = this.vanadium$reusableDescriptor;
			if (desc == null) {
				desc = RenderPassDescriptor.create(label);
				this.vanadium$reusableDescriptor = desc;
			}
			if ((Object) desc instanceof RenderPassDescriptorReuseAccess reuse) {
				RenderPassDescriptor.Attachment<Optional<Vector4fc>> colorAtt = this.vanadium$cachedColorAttachment;
				if (colorAtt == null || colorAtt.textureView() != colorTexture
					|| colorAtt.clearValue() != clearColor) {
					colorAtt = new RenderPassDescriptor.Attachment<>(colorTexture, clearColor);
					if (clearColor != null && clearColor.isEmpty()) {
						this.vanadium$cachedColorAttachment = colorAtt;
					}
				}
				RenderPassDescriptor.Attachment<OptionalDouble> depthAtt = null;
				if (depthTexture != null) {
					depthAtt = this.vanadium$cachedDepthAttachment;
					if (depthAtt == null || depthAtt.textureView() != depthTexture
						|| depthAtt.clearValue() != clearDepth) {
						depthAtt = new RenderPassDescriptor.Attachment<>(depthTexture, clearDepth);
						if (clearDepth != null && clearDepth.isEmpty()) {
							this.vanadium$cachedDepthAttachment = depthAtt;
						}
					}
				}
				reuse.vanadium$resetSingleColor(label, colorAtt, depthAtt, renderArea);
				return this.createRenderPass(desc);
			}
		}
		RenderPassDescriptor fallback = RenderPassDescriptor.create(label)
			.withColorAttachment(colorTexture, clearColor);
		if (depthTexture != null) {
			fallback.withDepthAttachment(depthTexture, clearDepth);
		}
		fallback.withRenderArea(renderArea);
		return this.createRenderPass(fallback);
	}
}
