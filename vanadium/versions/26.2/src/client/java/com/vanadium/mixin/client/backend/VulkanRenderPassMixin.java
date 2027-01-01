package com.vanadium.mixin.client.backend;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.render.TransferRangeTracker;
import com.vanadium.render.backend.DispatchSettings;
import com.vanadium.render.backend.VulkanDescriptorBindings;
import com.vanadium.render.backend.VulkanDescriptorPlan;
import com.vanadium.render.backend.VulkanEncoderBridge;
import com.vanadium.render.backend.VulkanRenderPassBridge;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vulkan.VulkanBindGroupLayout;
import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import com.mojang.blaze3d.vulkan.VulkanGpuBuffer;
import com.mojang.blaze3d.vulkan.VulkanGpuSampler;
import com.mojang.blaze3d.vulkan.VulkanGpuTextureView;
import com.mojang.blaze3d.vulkan.VulkanRenderPass;
import com.mojang.blaze3d.vulkan.VulkanRenderPipeline;
import com.mojang.blaze3d.vulkan.checkpoints.CheckpointExtension;
import java.util.HashMap;
import java.util.function.Supplier;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkViewport;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = VulkanRenderPass.class, priority = 500)
abstract class VulkanRenderPassMixin implements VulkanRenderPassBridge {
	@Shadow protected VulkanRenderPipeline pipeline;
	@Shadow @Final private VulkanDevice device;
	@Shadow @Final private VulkanCommandEncoder encoder;
	@Shadow @Final private CheckpointExtension.CheckpointStorage checkpointStorage;
	@Shadow @Final @Mutable private RenderPass.RenderArea renderArea;
	@Shadow @Final @Mutable private VkCommandBuffer commandBuffer;
	@Shadow @Final @Mutable private int outputWidth;
	@Shadow @Final @Mutable private int outputHeight;
	@Shadow @Final @Mutable private boolean hasDepth;
	@Shadow @Final @Mutable private Supplier<String> label;
	@Shadow protected int pushedDebugGroups;
	@Shadow private boolean anyDescriptorDirty;
	@Shadow @Final protected HashMap<String, GpuBufferSlice> uniforms;
	@Shadow @Final protected HashMap<String, ?> textures;
	@Shadow protected abstract VkCommandBuffer commandBuffer();
	@Shadow public abstract void disableScissor();

	@Unique private static final int VANADIUM_TRACKED_VERTEX_SLOTS = 16;
	// Render-thread persistent 16-byte off-heap scratch for zero-MemoryStack vkCmdBindVertexBuffers.
	@Unique private static final long VANADIUM$RT_VB_SCRATCH = MemoryUtil.nmemCalloc(1L, 16L);
	@Unique private static VkViewport.Buffer vanadium$rtViewport;
	@Unique private static VkRect2D.Buffer vanadium$rtScissor;
	@Unique private static long vanadium$rtScissorAddr;
	@Unique private boolean vanadium$cacheEnabled;
	@Unique private boolean vanadium$descriptorCacheEnabled;
	@Unique private boolean vanadium$pooledMaps;
	@Unique private VulkanRenderPipeline vanadium$boundPipeline;
	@Unique private VulkanDescriptorBindings vanadium$bindings;
	@Unique private VulkanBindGroupLayout vanadium$descriptorLayout;
	@Unique private VulkanDescriptorPlan vanadium$descriptorPlan;
	@Unique private long vanadium$vb0Handle;
	@Unique private long vanadium$vb0Offset;
	@Unique private long[] vanadium$vertexBindings;
	@Unique private int vanadium$knownVertexSlots;
	@Unique private long vanadium$indexBuffer;
	@Unique private IndexType vanadium$indexType;
	@Unique private boolean vanadium$scissorKnown;
	@Unique private int vanadium$scissorX;
	@Unique private int vanadium$scissorY;
	@Unique private int vanadium$scissorWidth;
	@Unique private int vanadium$scissorHeight;
	@Unique private int vanadium$defaultScissorX;
	@Unique private int vanadium$defaultScissorY;
	@Unique private int vanadium$defaultScissorWidth;
	@Unique private int vanadium$defaultScissorHeight;

	/**
	 * @author Vanadium
	 * @reason Eliminates redundant {@code vkCmdBindPipeline} calls and MixinExtras {@code @WrapMethod}
	 *         {@code Operation} closure allocations on every pipeline bind while preserving exact
	 *         vanilla validation and bind semantics.
	 */
	@Overwrite
	public void setPipeline(RenderPipeline requested) {
		if (vanadium$descriptorCacheEnabled
				&& pipeline != null && pipeline == vanadium$boundPipeline && pipeline.info() == requested) {
			return;
		}
		vanadium$boundPipeline = null;
		VulkanRenderPipeline compiled = ((VulkanDevicePipelineInvoker) (Object) this.device)
			.vanadium$invokeGetOrCompilePipeline(requested);
		this.pipeline = compiled;
		if (!compiled.isValid()) {
			throw new IllegalStateException("Pipeline is not valid (may contain invalid shaders?)");
		}
		this.anyDescriptorDirty = true;
		VK12.vkCmdBindPipeline(this.commandBuffer(), VK12.VK_PIPELINE_BIND_POINT_GRAPHICS,
			this.hasDepth ? compiled.withDepthPipeline() : compiled.withoutDepthPipeline());
		if (vanadium$descriptorCacheEnabled) {
			vanadium$boundPipeline = compiled;
		}
	}

	@Inject(method = "bindTexture", at = @At("HEAD"), cancellable = true)
	private void vanadium$fastBindTexture(String name, GpuTextureView view, GpuSampler sampler, CallbackInfo ci) {
		VulkanDescriptorBindings bindings = vanadium$activeBindings();
		if (bindings == null) {
			return;
		}
		int slot = VulkanDescriptorBindings.slot(name);
		if (slot < 0) {
			return;
		}
		if (view == null && sampler == null) {
			bindings.clearTexture(slot);
			ci.cancel();
			return;
		}
		if (view == null || sampler == null) {
			// Let vanilla throw IllegalArgumentException.
			return;
		}
		VulkanGpuTextureView vkView = (VulkanGpuTextureView) view;
		VulkanGpuSampler vkSampler = (VulkanGpuSampler) sampler;
		if (bindings.textureView(slot) != vkView || bindings.textureSampler(slot) != vkSampler) {
			bindings.setTexture(slot, vkView, vkSampler);
			anyDescriptorDirty = true;
		}
		ci.cancel();
	}

	@Inject(method = "setUniform(Ljava/lang/String;Lcom/mojang/blaze3d/buffers/GpuBuffer;)V",
		at = @At("HEAD"), cancellable = true)
	private void vanadium$unchangedBuffer(String name, GpuBuffer buffer, CallbackInfo ci) {
		VulkanDescriptorBindings bindings = vanadium$activeBindings();
		if (bindings != null && buffer != null) {
			int slot = VulkanDescriptorBindings.slot(name);
			if (slot >= 0) {
				if (!DispatchSettings.sameSlice(bindings.uniform(slot), buffer, 0L, buffer.size())) {
					bindings.uniform(slot, buffer.slice());
					anyDescriptorDirty = true;
				}
				ci.cancel();
			}
		}
	}

	@Inject(method = "setUniform(Ljava/lang/String;Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V",
		at = @At("HEAD"), cancellable = true)
	private void vanadium$unchangedSlice(String name, GpuBufferSlice slice, CallbackInfo ci) {
		VulkanDescriptorBindings bindings = vanadium$activeBindings();
		if (bindings != null) {
			int slot = VulkanDescriptorBindings.slot(name);
			if (slot >= 0) {
				if (!DispatchSettings.sameSlice(bindings.uniform(slot), slice)) {
					bindings.uniform(slot, slice);
					anyDescriptorDirty = true;
				}
				ci.cancel();
			}
		}
	}

	@Inject(method = "pushDescriptors", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/vulkan/VulkanRenderPipeline;layout()Lcom/mojang/blaze3d/vulkan/VulkanBindGroupLayout;"),
		cancellable = true)
	private void vanadium$pushDescriptors(CallbackInfo ci) {
		VulkanDescriptorBindings bindings = vanadium$activeBindings();
		if (bindings == null) {
			if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
				bridge.vanadium$markUntrackedGraphicsRead();
			}
			return;
		}
		VulkanBindGroupLayout layout = pipeline.layout();
		if (vanadium$descriptorLayout != layout) {
			vanadium$descriptorPlan = VulkanDescriptorPlan.of(layout);
			vanadium$descriptorLayout = layout;
		}
		vanadium$descriptorPlan.push(commandBuffer, pipeline.pipelineLayout(), device, encoder, bindings, uniforms, textures);
		anyDescriptorDirty = false;
		ci.cancel();
	}

	@Unique
	private VulkanDescriptorBindings vanadium$activeBindings() {
		if (!vanadium$descriptorCacheEnabled) {
			vanadium$releaseBindings();
			return null;
		}
		if (vanadium$bindings == null) {
			vanadium$bindings = VulkanDescriptorBindings.acquire(uniforms, textures);
		}
		return vanadium$bindings;
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates redundant vkCmdBindVertexBuffers calls and MixinExtras @WrapMethod Operation
	 *         lambda allocations on every terrain/entity/UI draw.
	 */
	@Overwrite
	public void setVertexBuffer(int slot, GpuBufferSlice slice) {
		if (slice == null) {
			if (slot >= 0 && slot < VANADIUM_TRACKED_VERTEX_SLOTS) {
				vanadium$knownVertexSlots &= ~(1 << slot);
			}
			return;
		}
		long handle = ((VulkanGpuBuffer) slice.buffer()).vkBuffer();
		long offset = slice.offset();
		if (vanadium$cacheEnabled && slot >= 0 && slot < VANADIUM_TRACKED_VERTEX_SLOTS) {
			if (slot == 0) {
				if ((vanadium$knownVertexSlots & 1) != 0
						&& vanadium$vb0Handle == handle && vanadium$vb0Offset == offset) {
					return;
				}
				vanadium$knownVertexSlots &= ~1;
				vanadium$bindVkVertexBuffer(slot, handle, offset);
				vanadium$vb0Handle = handle;
				vanadium$vb0Offset = offset;
				vanadium$knownVertexSlots |= 1;
				return;
			}
			int bit = 1 << slot;
			int index = slot * 2;
			if ((vanadium$knownVertexSlots & bit) != 0
					&& vanadium$vertexBindings[index] == handle && vanadium$vertexBindings[index + 1] == offset) {
				return;
			}
			vanadium$knownVertexSlots &= ~bit;
			vanadium$bindVkVertexBuffer(slot, handle, offset);
			if (vanadium$vertexBindings == null) {
				vanadium$vertexBindings = new long[VANADIUM_TRACKED_VERTEX_SLOTS * 2];
			}
			vanadium$vertexBindings[index] = handle;
			vanadium$vertexBindings[index + 1] = offset;
			vanadium$knownVertexSlots |= bit;
			return;
		}
		vanadium$knownVertexSlots = 0;
		vanadium$bindVkVertexBuffer(slot, handle, offset);
	}

	@Unique
	private void vanadium$bindVkVertexBuffer(int slot, long handle, long offset) {
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			bridge.vanadium$recordGraphicsBufferRead(handle, 0L, TransferRangeTracker.WHOLE);
		}
		if (VANADIUM$RT_VB_SCRATCH != 0L && RenderSystem.isOnRenderThread()) {
			MemoryUtil.memPutLong(VANADIUM$RT_VB_SCRATCH, handle);
			MemoryUtil.memPutLong(VANADIUM$RT_VB_SCRATCH + 8L, offset);
			VK12.nvkCmdBindVertexBuffers(commandBuffer(), slot, 1, VANADIUM$RT_VB_SCRATCH, VANADIUM$RT_VB_SCRATCH + 8L);
			return;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VK12.vkCmdBindVertexBuffers(commandBuffer(), slot, stack.longs(handle), stack.longs(offset));
		}
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates redundant vkCmdBindIndexBuffer calls and MixinExtras @WrapMethod Operation
	 *         lambda allocations on every indexed draw.
	 */
	@Overwrite
	public void setIndexBuffer(GpuBuffer buffer, IndexType type) {
		int vkType = switch (type) {
			case SHORT -> VK12.VK_INDEX_TYPE_UINT16;
			case INT -> VK12.VK_INDEX_TYPE_UINT32;
		};
		long handle = ((VulkanGpuBuffer) buffer).vkBuffer();
		if (vanadium$cacheEnabled && vanadium$indexType == type && vanadium$indexBuffer == handle) {
			return;
		}
		vanadium$indexType = null;
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			bridge.vanadium$recordGraphicsBufferRead(handle, 0L, TransferRangeTracker.WHOLE);
		}
		VK12.vkCmdBindIndexBuffer(commandBuffer(), handle, 0L, vkType);
		if (vanadium$cacheEnabled) {
			vanadium$indexBuffer = handle;
			vanadium$indexType = type;
		}
	}

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/HashMap;"))
	private HashMap<?, ?> vanadium$acquirePassMap() {
		if (RenderSystem.isOnRenderThread()
			&& !VulkanRenderPass.VALIDATION
			&& VanadiumCommon.config().backendVulkanDispatchCache
			&& ((Object) this).getClass() == VulkanRenderPass.class) {
			vanadium$pooledMaps = true;
			return VulkanDescriptorBindings.acquireMap();
		}
		return new HashMap<>();
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$initialScissor(CallbackInfo ci, @Local(argsOnly = true) RenderPass.RenderArea area) {
		vanadium$cacheEnabled = VanadiumCommon.config().backendVulkanDispatchCache;
		vanadium$descriptorCacheEnabled = vanadium$cacheEnabled && !VulkanRenderPass.VALIDATION
			&& ((Object) this).getClass() == VulkanRenderPass.class;
		if (area != null) {
			vanadium$defaultScissorX = area.x();
			vanadium$defaultScissorY = area.y();
			vanadium$defaultScissorWidth = area.width();
			vanadium$defaultScissorHeight = area.height();
			vanadium$rememberScissor(area.x(), area.y(), area.width(), area.height());
		} else {
			vanadium$defaultScissorX = 0;
			vanadium$defaultScissorY = 0;
			vanadium$defaultScissorWidth = outputWidth;
			vanadium$defaultScissorHeight = outputHeight;
		}
	}

	@Redirect(method = "<init>", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/vulkan/VkViewport;calloc(ILorg/lwjgl/system/MemoryStack;)Lorg/lwjgl/vulkan/VkViewport$Buffer;"))
	private VkViewport.Buffer vanadium$reuseViewportBuffer(int capacity, MemoryStack stack) {
		if (capacity == 1 && RenderSystem.isOnRenderThread()) {
			VkViewport.Buffer buf = vanadium$rtViewport;
			if (buf == null) {
				long addr = MemoryUtil.nmemCalloc(1, VkViewport.SIZEOF);
				if (addr == 0L) {
					return VkViewport.calloc(capacity, stack);
				}
				buf = VkViewport.create(addr, 1);
				vanadium$rtViewport = buf;
			}
			return buf;
		}
		return VkViewport.calloc(capacity, stack);
	}

	@Redirect(method = "setScissor", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/vulkan/VkRect2D;calloc(ILorg/lwjgl/system/MemoryStack;)Lorg/lwjgl/vulkan/VkRect2D$Buffer;"))
	private static VkRect2D.Buffer vanadium$reuseScissorBuffer(int capacity, MemoryStack stack) {
		if (capacity == 1 && RenderSystem.isOnRenderThread()) {
			VkRect2D.Buffer buf = vanadium$getRtScissor();
			if (buf != null) {
				return buf;
			}
		}
		return VkRect2D.calloc(capacity, stack);
	}

	@Unique
	private static VkRect2D.Buffer vanadium$getRtScissor() {
		VkRect2D.Buffer buf = vanadium$rtScissor;
		if (buf == null) {
			long addr = MemoryUtil.nmemCalloc(1, VkRect2D.SIZEOF);
			if (addr == 0L) {
				return null;
			}
			vanadium$rtScissorAddr = addr;
			buf = VkRect2D.create(addr, 1);
			vanadium$rtScissor = buf;
		}
		return buf;
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates redundant {@code vkCmdSetScissor}, {@code MemoryStack.stackPush()},
	 *         {@code VkRect2D.Buffer}, and MixinExtras {@code Operation} allocations on scissor updates.
	 */
	@Overwrite
	public void enableScissor(int x, int y, int width, int height) {
		if (vanadium$cacheEnabled && vanadium$scissorKnown
				&& x == vanadium$scissorX && y == vanadium$scissorY
				&& width == vanadium$scissorWidth && height == vanadium$scissorHeight) {
			return;
		}
		vanadium$scissorKnown = false;
		if (RenderSystem.isOnRenderThread() && vanadium$getRtScissor() != null) {
			long addr = vanadium$rtScissorAddr;
			MemoryUtil.memPutInt(addr + VkRect2D.OFFSET, x);
			MemoryUtil.memPutInt(addr + VkRect2D.OFFSET + 4, y);
			MemoryUtil.memPutInt(addr + VkRect2D.EXTENT, width);
			MemoryUtil.memPutInt(addr + VkRect2D.EXTENT + 4, height);
			VK12.nvkCmdSetScissor(commandBuffer(), 0, 1, addr);
		} else {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				VkRect2D.Buffer rect = VkRect2D.calloc(1, stack);
				rect.offset().set(x, y);
				rect.extent().set(width, height);
				VK12.vkCmdSetScissor(commandBuffer(), 0, rect);
			}
		}
		vanadium$rememberScissor(x, y, width, height);
	}

	@Unique
	private void vanadium$rememberScissor(int x, int y, int width, int height) {
		vanadium$scissorX = x;
		vanadium$scissorY = y;
		vanadium$scissorWidth = width;
		vanadium$scissorHeight = height;
		vanadium$scissorKnown = true;
	}

	@Override
	public VulkanDevice vanadium$device() {
		return device;
	}

	@Override
	public VulkanCommandEncoder vanadium$encoder() {
		return encoder;
	}

	@Override
	public VkCommandBuffer vanadium$commandBuffer() {
		return commandBuffer;
	}

	@Override
	public boolean vanadium$hasDepth() {
		return hasDepth;
	}

	@Inject(method = {"drawIndirect", "drawIndexedIndirect"}, at = @At("HEAD"))
	private void vanadium$trackIndirectBufferRead(GpuBufferSlice slice, int drawCount, CallbackInfo ci) {
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			if (slice != null && slice.buffer() instanceof VulkanGpuBuffer vk) {
				bridge.vanadium$recordGraphicsBufferRead(vk.vkBuffer(), slice.offset(), slice.length());
			} else {
				bridge.vanadium$markUntrackedGraphicsRead();
			}
		}
	}

	@Override
	public void vanadium$invalidateAfterExternalDraw() {
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			bridge.vanadium$markUntrackedGraphicsRead();
		}
		vanadium$boundPipeline = null;
		pipeline = null;
		anyDescriptorDirty = true;
		// External draws may bind their own vertex/index buffers; force the next vanilla bind.
		vanadium$knownVertexSlots = 0;
		vanadium$indexType = null;
	}

	@Override
	public boolean vanadium$canSuspend() {
		return pushedDebugGroups == 0;
	}

	@Override
	public void vanadium$prepareForReuse() {
		if (vanadium$scissorKnown
			&& (vanadium$scissorX != vanadium$defaultScissorX || vanadium$scissorY != vanadium$defaultScissorY
				|| vanadium$scissorWidth != vanadium$defaultScissorWidth
				|| vanadium$scissorHeight != vanadium$defaultScissorHeight)) {
			disableScissor();
		}
		if (!uniforms.isEmpty()) {
			uniforms.clear();
		}
		if (!textures.isEmpty()) {
			textures.clear();
		}
		if (vanadium$bindings != null) {
			vanadium$bindings.clear();
		}
		anyDescriptorDirty = true;
	}

	@Override
	public void vanadium$releaseBindings() {
		if (vanadium$bindings != null) {
			VulkanDescriptorBindings.release(vanadium$bindings);
			vanadium$bindings = null;
		}
		if (vanadium$pooledMaps) {
			vanadium$pooledMaps = false;
			VulkanDescriptorBindings.releaseMap(uniforms);
			VulkanDescriptorBindings.releaseMap(textures);
		}
	}

	@Override
	public boolean vanadium$canPool() {
		return !VulkanRenderPass.VALIDATION
			&& ((Object) this).getClass() == VulkanRenderPass.class
			&& pushedDebugGroups == 0;
	}

	@Override
	public void vanadium$parkForPool() {
		if (vanadium$bindings != null) {
			VulkanDescriptorBindings.release(vanadium$bindings);
			vanadium$bindings = null;
		}
		if (!uniforms.isEmpty()) {
			uniforms.clear();
		}
		if (!textures.isEmpty()) {
			textures.clear();
		}
		pipeline = null;
		pushedDebugGroups = 0;
		anyDescriptorDirty = false;
		commandBuffer = null;
		renderArea = null;
		label = null;
		vanadium$boundPipeline = null;
		vanadium$descriptorLayout = null;
		vanadium$descriptorPlan = null;
		vanadium$knownVertexSlots = 0;
		vanadium$indexType = null;
		vanadium$scissorKnown = false;
	}

	@Override
	public boolean vanadium$tryReinit(
		VulkanDevice dev,
		VulkanCommandEncoder enc,
		VkCommandBuffer cmdBuf,
		Object cpStorage,
		RenderPass.RenderArea area,
		int outWidth,
		int outHeight,
		boolean depth,
		Supplier<String> passLabel
	) {
		if (dev != this.device || enc != this.encoder || cpStorage != this.checkpointStorage
			|| VulkanRenderPass.VALIDATION || ((Object) this).getClass() != VulkanRenderPass.class) {
			return false;
		}
		this.commandBuffer = cmdBuf;
		this.renderArea = area;
		this.outputWidth = outWidth;
		this.outputHeight = outHeight;
		this.hasDepth = depth;
		this.label = passLabel;
		this.pushedDebugGroups = 0;
		this.pipeline = null;
		this.anyDescriptorDirty = false;
		this.vanadium$boundPipeline = null;
		this.vanadium$descriptorLayout = null;
		this.vanadium$descriptorPlan = null;
		this.vanadium$knownVertexSlots = 0;
		this.vanadium$indexType = null;
		this.vanadium$scissorKnown = false;
		this.vanadium$cacheEnabled = VanadiumCommon.config().backendVulkanDispatchCache;
		this.vanadium$descriptorCacheEnabled = this.vanadium$cacheEnabled;

		VkViewport.Buffer vp = vanadium$rtViewport;
		if (vp == null) {
			long addr = MemoryUtil.nmemCalloc(1, VkViewport.SIZEOF);
			if (addr != 0L) {
				vp = VkViewport.create(addr, 1);
				vanadium$rtViewport = vp;
			}
		}
		if (vp != null) {
			vp.x(0.0F).y(0.0F).width((float) outWidth).height((float) outHeight).minDepth(0.0F).maxDepth(1.0F);
			VK12.vkCmdSetViewport(cmdBuf, 0, vp);
		} else {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				VkViewport.Buffer stackVp = VkViewport.calloc(1, stack)
					.x(0.0F).y(0.0F).width((float) outWidth).height((float) outHeight).minDepth(0.0F).maxDepth(1.0F);
				VK12.vkCmdSetViewport(cmdBuf, 0, stackVp);
			}
		}

		int sx = area != null ? area.x() : 0;
		int sy = area != null ? area.y() : 0;
		int sw = area != null ? area.width() : outWidth;
		int sh = area != null ? area.height() : outHeight;
		this.vanadium$defaultScissorX = sx;
		this.vanadium$defaultScissorY = sy;
		this.vanadium$defaultScissorWidth = sw;
		this.vanadium$defaultScissorHeight = sh;
		if (area != null) {
			if (vanadium$getRtScissor() != null) {
				long addr = vanadium$rtScissorAddr;
				MemoryUtil.memPutInt(addr + VkRect2D.OFFSET, sx);
				MemoryUtil.memPutInt(addr + VkRect2D.OFFSET + 4, sy);
				MemoryUtil.memPutInt(addr + VkRect2D.EXTENT, sw);
				MemoryUtil.memPutInt(addr + VkRect2D.EXTENT + 4, sh);
				VK12.nvkCmdSetScissor(cmdBuf, 0, 1, addr);
			} else {
				try (MemoryStack stack = MemoryStack.stackPush()) {
					VkRect2D.Buffer rect = VkRect2D.calloc(1, stack);
					rect.offset().set(sx, sy);
					rect.extent().set(sw, sh);
					VK12.vkCmdSetScissor(cmdBuf, 0, rect);
				}
			}
			vanadium$rememberScissor(sx, sy, sw, sh);
		}
		return true;
	}
}
