package com.vanadium.mixin.client.backend;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.render.TransferRangeTracker;
import com.vanadium.render.backend.DispatchSettings;
import com.vanadium.render.backend.VulkanDescriptorPlan;
import com.vanadium.render.backend.VulkanEncoderBridge;
import com.vanadium.render.backend.VulkanRenderPassBridge;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.backend.api.BackendRenderPipeline;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuBuffer;
import com.mojang.renderpearl.backend.vulkan.VulkanRenderPass;
import com.mojang.renderpearl.backend.vulkan.VulkanRenderPipeline;
import com.mojang.renderpearl.backend.vulkan.checkpoints.CheckpointExtension;
import com.mojang.renderpearl.util.TextureViewAndSampler;
import it.unimi.dsi.fastutil.objects.ReferenceList;
import java.util.function.Supplier;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkExtent2D;
import org.lwjgl.vulkan.VkOffset2D;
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

/**
 * Render-pass bind cache and pre-compiled off-heap descriptor pusher for 26.3's
 * slot-indexed {@link VulkanRenderPass}.
 */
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
	@Shadow @Final protected ReferenceList<Object> uniforms;
	@Shadow public abstract void disableScissor();

	@Unique private static final int VANADIUM_TRACKED_VERTEX_SLOTS = 16;
	// Render-thread persistent 32-byte off-heap scratch: [0..7] vkBuffer, [8..15] offset, [16..31] VkRect2D.
	@Unique private static final long VANADIUM$RT_SCRATCH = MemoryUtil.nmemCalloc(1L, 32L);
	@Unique private static final int VANADIUM$RECT_OFFSET = 16;
	@Unique private static VkViewport.Buffer vanadium$rtViewport;
	@Unique private static VkRect2D.Buffer vanadium$rtScissor;

	@Unique private boolean vanadium$cacheEnabled;
	@Unique private VulkanRenderPipeline vanadium$boundPipeline;
	@Unique private VulkanRenderPipeline vanadium$planPipeline;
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
	@Unique private int vanadium$colorVkFormat;
	@Unique private int vanadium$depthVkFormat;
	@Unique private int vanadium$externalDrawSeq;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$initialState(CallbackInfo ci, @Local(argsOnly = true) RenderPass.RenderArea area) {
		vanadium$cacheEnabled = VanadiumCommon.config().backendVulkanDispatchCache;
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

	/**
	 * @author Vanadium
	 * @reason Eliminates redundant {@code vkCmdBindPipeline} calls and MixinExtras {@code Operation}
	 *         allocations on every pipeline bind while preserving exact vanilla semantics when disabled.
	 */
	@Overwrite
	public void setPipeline(BackendRenderPipeline requested) {
		if (!(requested instanceof VulkanRenderPipeline vkPipeline)) {
			throw new IllegalArgumentException("Pipeline must be instance of VulkanRenderPipeline");
		}
		if (vanadium$cacheEnabled && pipeline != null && pipeline == vanadium$boundPipeline && pipeline == vkPipeline) {
			return;
		}
		vanadium$boundPipeline = null;
		this.pipeline = vkPipeline;
		this.anyDescriptorDirty = true;
		this.uniforms.clear();
		this.uniforms.size(vkPipeline.uniforms().size());
		VK12.vkCmdBindPipeline(this.commandBuffer, VK12.VK_PIPELINE_BIND_POINT_GRAPHICS,
			this.hasDepth ? vkPipeline.withDepthPipeline() : vkPipeline.withoutDepthPipeline());
		if (vanadium$cacheEnabled) {
			vanadium$boundPipeline = vkPipeline;
		}
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates per-uniform {@code CallbackInfo} allocations and redundant dirty flags
	 *         when binding an identical buffer slice or texture/sampler pair.
	 */
	@Overwrite
	public void setUniform(int slot, Object value) {
		if (vanadium$cacheEnabled && slot >= 0 && slot < uniforms.size()) {
			Object prev = uniforms.get(slot);
			if (prev == value) {
				return;
			}
			if (prev instanceof GpuBufferSlice p && value instanceof GpuBufferSlice n && DispatchSettings.sameSlice(p, n)) {
				return;
			}
			if (prev instanceof TextureViewAndSampler p && value instanceof TextureViewAndSampler n
					&& p.view() == n.view() && p.sampler() == n.sampler()) {
				return;
			}
		}
		uniforms.set(slot, value);
		anyDescriptorDirty = true;
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates per-draw {@code CallbackInfo} allocations (called before every draw/indirect)
	 *         and pushes descriptors via pre-compiled off-heap native templates when dispatch caching is on.
	 */
	@Overwrite
	private void pushDescriptors() {
		if (!anyDescriptorDirty) {
			return;
		}
		VulkanRenderPipeline current = pipeline;
		if (current == null) {
			throw new AssertionError();
		}
		if (vanadium$planPipeline != current) {
			vanadium$descriptorPlan = VulkanDescriptorPlan.of(current);
			vanadium$planPipeline = current;
		}
		vanadium$descriptorPlan.push(commandBuffer, current.pipelineLayout(), device, encoder, uniforms, vanadium$cacheEnabled);
		anyDescriptorDirty = false;
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates redundant {@code vkCmdBindVertexBuffers}, {@code MemoryStack.stackPush()},
	 *         and MixinExtras {@code Operation} allocations on every vertex buffer bind.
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
				vanadium$emitBindVertexBuffer(slot, handle, offset);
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
			vanadium$emitBindVertexBuffer(slot, handle, offset);
			if (vanadium$vertexBindings == null) {
				vanadium$vertexBindings = new long[VANADIUM_TRACKED_VERTEX_SLOTS * 2];
			}
			vanadium$vertexBindings[index] = handle;
			vanadium$vertexBindings[index + 1] = offset;
			vanadium$knownVertexSlots |= bit;
			return;
		}
		if (!vanadium$cacheEnabled) {
			vanadium$knownVertexSlots = 0;
		}
		vanadium$emitBindVertexBuffer(slot, handle, offset);
	}

	@Unique
	private void vanadium$emitBindVertexBuffer(int slot, long handle, long offset) {
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			bridge.vanadium$recordGraphicsBufferRead(handle, 0L, TransferRangeTracker.WHOLE);
		}
		if (VANADIUM$RT_SCRATCH != 0L && RenderSystem.isOnRenderThread()) {
			MemoryUtil.memPutLong(VANADIUM$RT_SCRATCH, handle);
			MemoryUtil.memPutLong(VANADIUM$RT_SCRATCH + 8L, offset);
			VK12.nvkCmdBindVertexBuffers(commandBuffer, slot, 1, VANADIUM$RT_SCRATCH, VANADIUM$RT_SCRATCH + 8L);
			return;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VK12.vkCmdBindVertexBuffers(commandBuffer, slot, stack.longs(handle), stack.longs(offset));
		}
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates redundant {@code vkCmdBindIndexBuffer} calls and MixinExtras {@code Operation}
	 *         allocations on every index buffer bind.
	 */
	@Overwrite
	public void setIndexBuffer(GpuBuffer buffer, IndexType type) {
		long handle = ((VulkanGpuBuffer) buffer).vkBuffer();
		if (vanadium$cacheEnabled && type != null && vanadium$indexType == type && vanadium$indexBuffer == handle) {
			return;
		}
		vanadium$indexType = null;
		int vkType = switch (type) {
			case SHORT -> VK12.VK_INDEX_TYPE_UINT16;
			case INT -> VK12.VK_INDEX_TYPE_UINT32;
		};
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			bridge.vanadium$recordGraphicsBufferRead(handle, 0L, TransferRangeTracker.WHOLE);
		}
		VK12.vkCmdBindIndexBuffer(commandBuffer, handle, 0L, vkType);
		if (vanadium$cacheEnabled) {
			vanadium$indexBuffer = handle;
			vanadium$indexType = type;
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
		if (capacity == 1 && VANADIUM$RT_SCRATCH != 0L && RenderSystem.isOnRenderThread()) {
			VkRect2D.Buffer buf = vanadium$rtScissor;
			if (buf == null) {
				buf = VkRect2D.create(VANADIUM$RT_SCRATCH + VANADIUM$RECT_OFFSET, 1);
				vanadium$rtScissor = buf;
			}
			return buf;
		}
		return VkRect2D.calloc(capacity, stack);
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates redundant {@code vkCmdSetScissor}, {@code MemoryStack.stackPush()},
	 *         {@code VkRect2D.Buffer}, and MixinExtras {@code Operation} allocations.
	 */
	@Overwrite
	public void enableScissor(int x, int y, int width, int height) {
		if (vanadium$cacheEnabled && vanadium$scissorKnown
				&& x == vanadium$scissorX && y == vanadium$scissorY
				&& width == vanadium$scissorWidth && height == vanadium$scissorHeight) {
			return;
		}
		vanadium$scissorKnown = false;
		if (VANADIUM$RT_SCRATCH != 0L && RenderSystem.isOnRenderThread()) {
			long rect = VANADIUM$RT_SCRATCH + VANADIUM$RECT_OFFSET;
			MemoryUtil.memPutInt(rect + VkRect2D.OFFSET + VkOffset2D.X, x);
			MemoryUtil.memPutInt(rect + VkRect2D.OFFSET + VkOffset2D.Y, y);
			MemoryUtil.memPutInt(rect + VkRect2D.EXTENT + VkExtent2D.WIDTH, width);
			MemoryUtil.memPutInt(rect + VkRect2D.EXTENT + VkExtent2D.HEIGHT, height);
			VK12.nvkCmdSetScissor(commandBuffer, 0, 1, rect);
		} else {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				VkRect2D.Buffer rect = VkRect2D.calloc(1, stack);
				rect.offset().set(x, y);
				rect.extent().set(width, height);
				VK12.vkCmdSetScissor(commandBuffer, 0, rect);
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

	@Override
	public boolean vanadium$isPipelineValid() {
		return pipeline != null;
	}

	@Override
	public int vanadium$externalDrawSeq() {
		return vanadium$externalDrawSeq;
	}

	@Override
	public int vanadium$colorVkFormat() {
		return vanadium$colorVkFormat;
	}

	@Override
	public int vanadium$depthVkFormat() {
		return vanadium$depthVkFormat;
	}

	@Override
	public void vanadium$setAttachmentFormats(int colorVkFormat, int depthVkFormat) {
		vanadium$colorVkFormat = colorVkFormat;
		vanadium$depthVkFormat = depthVkFormat;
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
		vanadium$knownVertexSlots = 0;
		vanadium$indexType = null;
		vanadium$externalDrawSeq++;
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
		for (int i = 0, n = uniforms.size(); i < n; i++) {
			if (uniforms.get(i) != null) {
				uniforms.set(i, null);
			}
		}
		anyDescriptorDirty = true;
	}

	@Override
	public void vanadium$releaseBindings() {
		// 26.3 binds directly into VulkanRenderPass.uniforms without pooled binding arrays.
	}

	@Override
	public boolean vanadium$canPool() {
		return ((Object) this).getClass() == VulkanRenderPass.class && pushedDebugGroups == 0;
	}

	@Override
	public void vanadium$parkForPool() {
		if (!uniforms.isEmpty()) {
			uniforms.clear();
		}
		pipeline = null;
		pushedDebugGroups = 0;
		anyDescriptorDirty = false;
		commandBuffer = null;
		renderArea = null;
		label = null;
		vanadium$boundPipeline = null;
		vanadium$planPipeline = null;
		vanadium$descriptorPlan = null;
		vanadium$knownVertexSlots = 0;
		vanadium$indexType = null;
		vanadium$scissorKnown = false;
		vanadium$colorVkFormat = 0;
		vanadium$depthVkFormat = 0;
		vanadium$externalDrawSeq = 0;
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
			|| ((Object) this).getClass() != VulkanRenderPass.class) {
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
		this.vanadium$planPipeline = null;
		this.vanadium$descriptorPlan = null;
		this.vanadium$knownVertexSlots = 0;
		this.vanadium$indexType = null;
		this.vanadium$scissorKnown = false;
		this.vanadium$colorVkFormat = 0;
		this.vanadium$depthVkFormat = 0;
		this.vanadium$externalDrawSeq = 0;
		this.vanadium$cacheEnabled = VanadiumCommon.config().backendVulkanDispatchCache;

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
			if (VANADIUM$RT_SCRATCH != 0L) {
				long rect = VANADIUM$RT_SCRATCH + VANADIUM$RECT_OFFSET;
				MemoryUtil.memPutInt(rect + VkRect2D.OFFSET + VkOffset2D.X, sx);
				MemoryUtil.memPutInt(rect + VkRect2D.OFFSET + VkOffset2D.Y, sy);
				MemoryUtil.memPutInt(rect + VkRect2D.EXTENT + VkExtent2D.WIDTH, sw);
				MemoryUtil.memPutInt(rect + VkRect2D.EXTENT + VkExtent2D.HEIGHT, sh);
				VK12.nvkCmdSetScissor(cmdBuf, 0, 1, rect);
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
