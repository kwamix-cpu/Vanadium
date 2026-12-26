package com.gauntlet.mixin.client.backend;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.render.TransferRangeTracker;
import com.gauntlet.render.backend.DispatchSettings;
import com.gauntlet.render.backend.VulkanDescriptorBindings;
import com.gauntlet.render.backend.VulkanDescriptorPlan;
import com.gauntlet.render.backend.VulkanEncoderBridge;
import com.gauntlet.render.backend.VulkanRenderPassBridge;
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

@Mixin(VulkanRenderPass.class)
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

	@Unique private static final int GAUNTLET_TRACKED_VERTEX_SLOTS = 16;
	// Render-thread persistent 16-byte off-heap scratch for zero-MemoryStack vkCmdBindVertexBuffers.
	@Unique private static final long GAUNTLET$RT_VB_SCRATCH = MemoryUtil.nmemCalloc(1L, 16L);
	@Unique private static VkViewport.Buffer gauntlet$rtViewport;
	@Unique private static VkRect2D.Buffer gauntlet$rtScissor;
	@Unique private static long gauntlet$rtScissorAddr;
	@Unique private boolean gauntlet$cacheEnabled;
	@Unique private boolean gauntlet$descriptorCacheEnabled;
	@Unique private boolean gauntlet$pooledMaps;
	@Unique private VulkanRenderPipeline gauntlet$boundPipeline;
	@Unique private VulkanDescriptorBindings gauntlet$bindings;
	@Unique private VulkanBindGroupLayout gauntlet$descriptorLayout;
	@Unique private VulkanDescriptorPlan gauntlet$descriptorPlan;
	@Unique private long gauntlet$vb0Handle;
	@Unique private long gauntlet$vb0Offset;
	@Unique private long[] gauntlet$vertexBindings;
	@Unique private int gauntlet$knownVertexSlots;
	@Unique private long gauntlet$indexBuffer;
	@Unique private IndexType gauntlet$indexType;
	@Unique private boolean gauntlet$scissorKnown;
	@Unique private int gauntlet$scissorX;
	@Unique private int gauntlet$scissorY;
	@Unique private int gauntlet$scissorWidth;
	@Unique private int gauntlet$scissorHeight;
	@Unique private int gauntlet$defaultScissorX;
	@Unique private int gauntlet$defaultScissorY;
	@Unique private int gauntlet$defaultScissorWidth;
	@Unique private int gauntlet$defaultScissorHeight;

	/**
	 * @author Gauntlet
	 * @reason Eliminates redundant {@code vkCmdBindPipeline} calls and MixinExtras {@code @WrapMethod}
	 *         {@code Operation} closure allocations on every pipeline bind while preserving exact
	 *         vanilla validation and bind semantics.
	 */
	@Overwrite
	public void setPipeline(RenderPipeline requested) {
		if (gauntlet$descriptorCacheEnabled
				&& pipeline != null && pipeline == gauntlet$boundPipeline && pipeline.info() == requested) {
			return;
		}
		gauntlet$boundPipeline = null;
		VulkanRenderPipeline compiled = ((VulkanDevicePipelineInvoker) (Object) this.device)
			.gauntlet$invokeGetOrCompilePipeline(requested);
		this.pipeline = compiled;
		if (!compiled.isValid()) {
			throw new IllegalStateException("Pipeline is not valid (may contain invalid shaders?)");
		}
		this.anyDescriptorDirty = true;
		VK12.vkCmdBindPipeline(this.commandBuffer(), VK12.VK_PIPELINE_BIND_POINT_GRAPHICS,
			this.hasDepth ? compiled.withDepthPipeline() : compiled.withoutDepthPipeline());
		if (gauntlet$descriptorCacheEnabled) {
			gauntlet$boundPipeline = compiled;
		}
	}

	@Inject(method = "bindTexture", at = @At("HEAD"), cancellable = true)
	private void gauntlet$fastBindTexture(String name, GpuTextureView view, GpuSampler sampler, CallbackInfo ci) {
		VulkanDescriptorBindings bindings = gauntlet$activeBindings();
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
	private void gauntlet$unchangedBuffer(String name, GpuBuffer buffer, CallbackInfo ci) {
		VulkanDescriptorBindings bindings = gauntlet$activeBindings();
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
	private void gauntlet$unchangedSlice(String name, GpuBufferSlice slice, CallbackInfo ci) {
		VulkanDescriptorBindings bindings = gauntlet$activeBindings();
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
	private void gauntlet$pushDescriptors(CallbackInfo ci) {
		VulkanDescriptorBindings bindings = gauntlet$activeBindings();
		if (bindings == null) {
			if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
				bridge.gauntlet$markUntrackedGraphicsRead();
			}
			return;
		}
		VulkanBindGroupLayout layout = pipeline.layout();
		if (gauntlet$descriptorLayout != layout) {
			gauntlet$descriptorPlan = VulkanDescriptorPlan.of(layout);
			gauntlet$descriptorLayout = layout;
		}
		gauntlet$descriptorPlan.push(commandBuffer, pipeline.pipelineLayout(), device, encoder, bindings, uniforms, textures);
		anyDescriptorDirty = false;
		ci.cancel();
	}

	@Unique
	private VulkanDescriptorBindings gauntlet$activeBindings() {
		if (!gauntlet$descriptorCacheEnabled) {
			gauntlet$releaseBindings();
			return null;
		}
		if (gauntlet$bindings == null) {
			gauntlet$bindings = VulkanDescriptorBindings.acquire(uniforms, textures);
		}
		return gauntlet$bindings;
	}

	/**
	 * @author Gauntlet
	 * @reason Eliminates redundant vkCmdBindVertexBuffers calls and MixinExtras @WrapMethod Operation
	 *         lambda allocations on every terrain/entity/UI draw.
	 */
	@Overwrite
	public void setVertexBuffer(int slot, GpuBufferSlice slice) {
		if (slice == null) {
			if (slot >= 0 && slot < GAUNTLET_TRACKED_VERTEX_SLOTS) {
				gauntlet$knownVertexSlots &= ~(1 << slot);
			}
			return;
		}
		long handle = ((VulkanGpuBuffer) slice.buffer()).vkBuffer();
		long offset = slice.offset();
		if (gauntlet$cacheEnabled && slot >= 0 && slot < GAUNTLET_TRACKED_VERTEX_SLOTS) {
			if (slot == 0) {
				if ((gauntlet$knownVertexSlots & 1) != 0
						&& gauntlet$vb0Handle == handle && gauntlet$vb0Offset == offset) {
					return;
				}
				gauntlet$knownVertexSlots &= ~1;
				gauntlet$bindVkVertexBuffer(slot, handle, offset);
				gauntlet$vb0Handle = handle;
				gauntlet$vb0Offset = offset;
				gauntlet$knownVertexSlots |= 1;
				return;
			}
			int bit = 1 << slot;
			int index = slot * 2;
			if ((gauntlet$knownVertexSlots & bit) != 0
					&& gauntlet$vertexBindings[index] == handle && gauntlet$vertexBindings[index + 1] == offset) {
				return;
			}
			gauntlet$knownVertexSlots &= ~bit;
			gauntlet$bindVkVertexBuffer(slot, handle, offset);
			if (gauntlet$vertexBindings == null) {
				gauntlet$vertexBindings = new long[GAUNTLET_TRACKED_VERTEX_SLOTS * 2];
			}
			gauntlet$vertexBindings[index] = handle;
			gauntlet$vertexBindings[index + 1] = offset;
			gauntlet$knownVertexSlots |= bit;
			return;
		}
		gauntlet$knownVertexSlots = 0;
		gauntlet$bindVkVertexBuffer(slot, handle, offset);
	}

	@Unique
	private void gauntlet$bindVkVertexBuffer(int slot, long handle, long offset) {
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			bridge.gauntlet$recordGraphicsBufferRead(handle, 0L, TransferRangeTracker.WHOLE);
		}
		if (GAUNTLET$RT_VB_SCRATCH != 0L && RenderSystem.isOnRenderThread()) {
			MemoryUtil.memPutLong(GAUNTLET$RT_VB_SCRATCH, handle);
			MemoryUtil.memPutLong(GAUNTLET$RT_VB_SCRATCH + 8L, offset);
			VK12.nvkCmdBindVertexBuffers(commandBuffer(), slot, 1, GAUNTLET$RT_VB_SCRATCH, GAUNTLET$RT_VB_SCRATCH + 8L);
			return;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VK12.vkCmdBindVertexBuffers(commandBuffer(), slot, stack.longs(handle), stack.longs(offset));
		}
	}

	/**
	 * @author Gauntlet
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
		if (gauntlet$cacheEnabled && gauntlet$indexType == type && gauntlet$indexBuffer == handle) {
			return;
		}
		gauntlet$indexType = null;
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			bridge.gauntlet$recordGraphicsBufferRead(handle, 0L, TransferRangeTracker.WHOLE);
		}
		VK12.vkCmdBindIndexBuffer(commandBuffer(), handle, 0L, vkType);
		if (gauntlet$cacheEnabled) {
			gauntlet$indexBuffer = handle;
			gauntlet$indexType = type;
		}
	}

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/HashMap;"))
	private HashMap<?, ?> gauntlet$acquirePassMap() {
		if (RenderSystem.isOnRenderThread()
			&& !VulkanRenderPass.VALIDATION
			&& GauntletCommon.config().backendVulkanDispatchCache
			&& ((Object) this).getClass() == VulkanRenderPass.class) {
			gauntlet$pooledMaps = true;
			return VulkanDescriptorBindings.acquireMap();
		}
		return new HashMap<>();
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void gauntlet$initialScissor(CallbackInfo ci, @Local(argsOnly = true) RenderPass.RenderArea area) {
		gauntlet$cacheEnabled = GauntletCommon.config().backendVulkanDispatchCache;
		gauntlet$descriptorCacheEnabled = gauntlet$cacheEnabled && !VulkanRenderPass.VALIDATION
			&& ((Object) this).getClass() == VulkanRenderPass.class;
		if (area != null) {
			gauntlet$defaultScissorX = area.x();
			gauntlet$defaultScissorY = area.y();
			gauntlet$defaultScissorWidth = area.width();
			gauntlet$defaultScissorHeight = area.height();
			gauntlet$rememberScissor(area.x(), area.y(), area.width(), area.height());
		} else {
			gauntlet$defaultScissorX = 0;
			gauntlet$defaultScissorY = 0;
			gauntlet$defaultScissorWidth = outputWidth;
			gauntlet$defaultScissorHeight = outputHeight;
		}
	}

	@Redirect(method = "<init>", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/vulkan/VkViewport;calloc(ILorg/lwjgl/system/MemoryStack;)Lorg/lwjgl/vulkan/VkViewport$Buffer;"))
	private VkViewport.Buffer gauntlet$reuseViewportBuffer(int capacity, MemoryStack stack) {
		if (capacity == 1 && RenderSystem.isOnRenderThread()) {
			VkViewport.Buffer buf = gauntlet$rtViewport;
			if (buf == null) {
				long addr = MemoryUtil.nmemCalloc(1, VkViewport.SIZEOF);
				if (addr == 0L) {
					return VkViewport.calloc(capacity, stack);
				}
				buf = VkViewport.create(addr, 1);
				gauntlet$rtViewport = buf;
			}
			return buf;
		}
		return VkViewport.calloc(capacity, stack);
	}

	@Redirect(method = "setScissor", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/vulkan/VkRect2D;calloc(ILorg/lwjgl/system/MemoryStack;)Lorg/lwjgl/vulkan/VkRect2D$Buffer;"))
	private static VkRect2D.Buffer gauntlet$reuseScissorBuffer(int capacity, MemoryStack stack) {
		if (capacity == 1 && RenderSystem.isOnRenderThread()) {
			VkRect2D.Buffer buf = gauntlet$getRtScissor();
			if (buf != null) {
				return buf;
			}
		}
		return VkRect2D.calloc(capacity, stack);
	}

	@Unique
	private static VkRect2D.Buffer gauntlet$getRtScissor() {
		VkRect2D.Buffer buf = gauntlet$rtScissor;
		if (buf == null) {
			long addr = MemoryUtil.nmemCalloc(1, VkRect2D.SIZEOF);
			if (addr == 0L) {
				return null;
			}
			gauntlet$rtScissorAddr = addr;
			buf = VkRect2D.create(addr, 1);
			gauntlet$rtScissor = buf;
		}
		return buf;
	}

	/**
	 * @author Gauntlet
	 * @reason Eliminates redundant {@code vkCmdSetScissor}, {@code MemoryStack.stackPush()},
	 *         {@code VkRect2D.Buffer}, and MixinExtras {@code Operation} allocations on scissor updates.
	 */
	@Overwrite
	public void enableScissor(int x, int y, int width, int height) {
		if (gauntlet$cacheEnabled && gauntlet$scissorKnown
				&& x == gauntlet$scissorX && y == gauntlet$scissorY
				&& width == gauntlet$scissorWidth && height == gauntlet$scissorHeight) {
			return;
		}
		gauntlet$scissorKnown = false;
		if (RenderSystem.isOnRenderThread() && gauntlet$getRtScissor() != null) {
			long addr = gauntlet$rtScissorAddr;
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
		gauntlet$rememberScissor(x, y, width, height);
	}

	@Unique
	private void gauntlet$rememberScissor(int x, int y, int width, int height) {
		gauntlet$scissorX = x;
		gauntlet$scissorY = y;
		gauntlet$scissorWidth = width;
		gauntlet$scissorHeight = height;
		gauntlet$scissorKnown = true;
	}

	@Override
	public VulkanDevice gauntlet$device() {
		return device;
	}

	@Override
	public VulkanCommandEncoder gauntlet$encoder() {
		return encoder;
	}

	@Override
	public VkCommandBuffer gauntlet$commandBuffer() {
		return commandBuffer;
	}

	@Override
	public boolean gauntlet$hasDepth() {
		return hasDepth;
	}

	@Inject(method = {"drawIndirect", "drawIndexedIndirect"}, at = @At("HEAD"))
	private void gauntlet$trackIndirectBufferRead(GpuBufferSlice slice, int drawCount, CallbackInfo ci) {
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			if (slice != null && slice.buffer() instanceof VulkanGpuBuffer vk) {
				bridge.gauntlet$recordGraphicsBufferRead(vk.vkBuffer(), slice.offset(), slice.length());
			} else {
				bridge.gauntlet$markUntrackedGraphicsRead();
			}
		}
	}

	@Override
	public void gauntlet$invalidateAfterExternalDraw() {
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			bridge.gauntlet$markUntrackedGraphicsRead();
		}
		gauntlet$boundPipeline = null;
		pipeline = null;
		anyDescriptorDirty = true;
		// External draws may bind their own vertex/index buffers; force the next vanilla bind.
		gauntlet$knownVertexSlots = 0;
		gauntlet$indexType = null;
	}

	@Override
	public boolean gauntlet$canSuspend() {
		return pushedDebugGroups == 0;
	}

	@Override
	public void gauntlet$prepareForReuse() {
		if (gauntlet$scissorKnown
			&& (gauntlet$scissorX != gauntlet$defaultScissorX || gauntlet$scissorY != gauntlet$defaultScissorY
				|| gauntlet$scissorWidth != gauntlet$defaultScissorWidth
				|| gauntlet$scissorHeight != gauntlet$defaultScissorHeight)) {
			disableScissor();
		}
		if (!uniforms.isEmpty()) {
			uniforms.clear();
		}
		if (!textures.isEmpty()) {
			textures.clear();
		}
		if (gauntlet$bindings != null) {
			gauntlet$bindings.clear();
		}
		anyDescriptorDirty = true;
	}

	@Override
	public void gauntlet$releaseBindings() {
		if (gauntlet$bindings != null) {
			VulkanDescriptorBindings.release(gauntlet$bindings);
			gauntlet$bindings = null;
		}
		if (gauntlet$pooledMaps) {
			gauntlet$pooledMaps = false;
			VulkanDescriptorBindings.releaseMap(uniforms);
			VulkanDescriptorBindings.releaseMap(textures);
		}
	}

	@Override
	public boolean gauntlet$canPool() {
		return !VulkanRenderPass.VALIDATION
			&& ((Object) this).getClass() == VulkanRenderPass.class
			&& pushedDebugGroups == 0;
	}

	@Override
	public void gauntlet$parkForPool() {
		if (gauntlet$bindings != null) {
			VulkanDescriptorBindings.release(gauntlet$bindings);
			gauntlet$bindings = null;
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
		gauntlet$boundPipeline = null;
		gauntlet$descriptorLayout = null;
		gauntlet$descriptorPlan = null;
		gauntlet$knownVertexSlots = 0;
		gauntlet$indexType = null;
		gauntlet$scissorKnown = false;
	}

	@Override
	public boolean gauntlet$tryReinit(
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
		this.gauntlet$boundPipeline = null;
		this.gauntlet$descriptorLayout = null;
		this.gauntlet$descriptorPlan = null;
		this.gauntlet$knownVertexSlots = 0;
		this.gauntlet$indexType = null;
		this.gauntlet$scissorKnown = false;
		this.gauntlet$cacheEnabled = GauntletCommon.config().backendVulkanDispatchCache;
		this.gauntlet$descriptorCacheEnabled = this.gauntlet$cacheEnabled;

		VkViewport.Buffer vp = gauntlet$rtViewport;
		if (vp == null) {
			long addr = MemoryUtil.nmemCalloc(1, VkViewport.SIZEOF);
			if (addr != 0L) {
				vp = VkViewport.create(addr, 1);
				gauntlet$rtViewport = vp;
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
		this.gauntlet$defaultScissorX = sx;
		this.gauntlet$defaultScissorY = sy;
		this.gauntlet$defaultScissorWidth = sw;
		this.gauntlet$defaultScissorHeight = sh;
		if (area != null) {
			if (gauntlet$getRtScissor() != null) {
				long addr = gauntlet$rtScissorAddr;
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
			gauntlet$rememberScissor(sx, sy, sw, sh);
		}
		return true;
	}
}
