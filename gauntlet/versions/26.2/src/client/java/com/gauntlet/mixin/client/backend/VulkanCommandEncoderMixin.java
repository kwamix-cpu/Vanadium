package com.gauntlet.mixin.client.backend;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.config.GauntletConfig;
import com.gauntlet.core.pacing.VulkanReflexController;
import com.gauntlet.core.render.SubmitDepth;
import com.gauntlet.core.render.TransferRangeTracker;
import com.gauntlet.platform.RenderPlatform;
import com.gauntlet.platform.Win32DisplayRuntime;
import com.gauntlet.render.backend.VulkanAsyncPresenter;
import com.gauntlet.render.backend.VulkanDescriptorPlan;
import com.gauntlet.render.backend.VulkanDiagTracker;
import com.gauntlet.render.backend.VulkanEncoderBridge;
import com.gauntlet.render.backend.VulkanLowLatencyRuntime;
import com.gauntlet.render.backend.VulkanNativeLowLatency;
import com.gauntlet.render.backend.VulkanModernCapabilities;
import com.gauntlet.render.backend.VulkanRenderPassBridge;
import com.gauntlet.render.backend.VulkanSharedFence;
import com.gauntlet.render.backend.VulkanTransientMemoryFastAccess;
import com.gauntlet.render.pacing.GauntletPacerRuntime;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.systems.RenderPassDescriptor;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import com.mojang.blaze3d.vulkan.VulkanGpuBuffer;
import com.mojang.blaze3d.vulkan.VulkanGpuTexture;
import com.mojang.blaze3d.vulkan.VulkanQueue;
import com.mojang.blaze3d.vulkan.VulkanRenderPass;
import com.mojang.blaze3d.vulkan.VulkanTransientMemory;
import com.mojang.blaze3d.vulkan.VulkanUtils;
import com.mojang.blaze3d.vulkan.checkpoints.CheckpointExtension;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.EXTMeshShader;
import org.lwjgl.vulkan.KHRDynamicRendering;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkMemoryBarrier2;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkRenderingAttachmentInfo;
import org.lwjgl.vulkan.VkRenderingInfo;
import org.lwjgl.vulkan.VkSemaphoreWaitInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replaces Blaze3D Vulkan's unconditional {@code ALL_COMMANDS | MEMORY_READ | MEMORY_WRITE}
 * full-GPU drain barriers after every single buffer/texture upload and render pass with
 * coalesced, stage-scoped Synchronization2 barriers (no redundant {@code MEMORY_READ} source
 * access flushes, and consecutive uploads coalesce into a single barrier before the next
 * render pass or dependent transfer). Buffer transfers are tracked by byte range, so uploads and
 * GPU copies into disjoint ranges of one buffer (the terrain vertex heap) share that barrier; only
 * overlapping writes, reads of a written range, or a full table flush early.
 *
 * <p>Also hands {@code vkQueueSubmit2KHR} to {@link VulkanAsyncPresenter}'s FIFO worker and
 * records barriers / semaphore polls through one preallocated off-heap scratch block per encoder
 * (no {@code MemoryStack} push or struct setup per call on the render thread).
 */
@Mixin(VulkanCommandEncoder.class)
abstract class VulkanCommandEncoderMixin implements VulkanEncoderBridge {
	@Unique
	private static final long GAUNTLET$STAGE_TRANSFER = KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR;
	@Unique
	private static final long GAUNTLET$STAGE_ALL_GRAPHICS = KHRSynchronization2.VK_PIPELINE_STAGE_2_ALL_GRAPHICS_BIT_KHR;
	@Unique
	private static final long GAUNTLET$STAGE_COMPUTE = KHRSynchronization2.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT_KHR;
	@Unique
	private static final long GAUNTLET$STAGE_DRAW_INDIRECT = KHRSynchronization2.VK_PIPELINE_STAGE_2_DRAW_INDIRECT_BIT_KHR;
	@Unique
	private static final long GAUNTLET$STAGE_MESH = EXTMeshShader.VK_PIPELINE_STAGE_MESH_SHADER_BIT_EXT;
	@Unique
	private static final long GAUNTLET$STAGE_TASK = EXTMeshShader.VK_PIPELINE_STAGE_TASK_SHADER_BIT_EXT;

	@Unique
	private static final long GAUNTLET$ACCESS_TRANSFER_WRITE = KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR;
	@Unique
	private static final long GAUNTLET$ACCESS_GRAPHICS_WRITE =
		KHRSynchronization2.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT_KHR;
	@Unique
	private static final long GAUNTLET$ACCESS_TRANSFER_CONSUMERS =
		KHRSynchronization2.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_INDEX_READ_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_UNIFORM_READ_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_SHADER_READ_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_TRANSFER_READ_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR;
	@Unique
	private static final long GAUNTLET$ACCESS_ALL_CONSUMERS =
		GAUNTLET$ACCESS_TRANSFER_CONSUMERS
			| KHRSynchronization2.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT_KHR;

	// Scratch block layout: VkMemoryBarrier2 | VkDependencyInfo | uint64 semaphore counter | VkBufferCopy | uint64[2] gpu timestamps
	@Unique
	private static final int GAUNTLET$DEP_OFFSET = VkMemoryBarrier2.SIZEOF;
	@Unique
	private static final int GAUNTLET$SEM_VALUE_OFFSET = GAUNTLET$DEP_OFFSET + VkDependencyInfo.SIZEOF;
	@Unique
	private static final int GAUNTLET$COPY_OFFSET = GAUNTLET$SEM_VALUE_OFFSET + 8;
	@Unique
	private static final int GAUNTLET$TS_OFFSET = (GAUNTLET$COPY_OFFSET + VkBufferCopy.SIZEOF + 7) & ~7;
	@Unique
	private static final int GAUNTLET$SCRATCH_SIZE = (GAUNTLET$TS_OFFSET + 16 + 15) & ~15;

	@Shadow @Final private VulkanDevice device;
	@Shadow @Final private VulkanTransientMemory transientMemory;
	@Shadow @Final private long submitSemaphore;
	@Shadow private long currentSubmitIndex;
	@Shadow private long completedSubmitIndex;
	@Shadow private VkCommandBuffer currentCommandBuffer;
	@Shadow private VulkanRenderPass currentRenderPass;
	@Shadow protected abstract VkCommandBuffer commandBuffer();
	@Shadow protected abstract void memoryBarrier(MemoryStack stack);

	@Unique private static final long GAUNTLET$ZERO_POLL_COALESCE_NS = 50_000L;

	@Unique private boolean gauntlet$pendingGraphics;
	@Unique private boolean gauntlet$pendingImageTransfer;
	@Unique private final TransferRangeTracker gauntlet$transfers = new TransferRangeTracker();
	@Unique private final TransferRangeTracker gauntlet$graphicsReads = new TransferRangeTracker();
	@Unique private long gauntlet$zeroPollSubmitIndex = -1L;
	@Unique private long gauntlet$zeroPollNs;
	@Unique private long gauntlet$cachedFenceSubmitIndex = -1L;
	@Unique private VulkanSharedFence gauntlet$cachedFence;
	@Unique private long gauntlet$submitStartNs;
	@Unique private long gauntlet$waitStartNs;
	@Unique private long gauntlet$scratch;
	@Unique private long gauntlet$tsPool;
	@Unique private float gauntlet$timestampPeriod;
	@Unique private boolean gauntlet$tsUnsupported;
	@Unique private boolean gauntlet$tsStartWritten;
	// 4-slot x 2-query timestamp ring (TOP_OF_PIPE at slot*2, BOTTOM_OF_PIPE in blit CB at slot*2+1).
	@Unique private final boolean[] gauntlet$tsEndWritten = new boolean[4];
	@Unique private final long[] gauntlet$tsSlotSubmit = new long[]{-1L, -1L, -1L, -1L};
	@Unique private long gauntlet$lastRetiredEndTicks;
	@Unique private long gauntlet$lastRetiredSubmitId = Long.MIN_VALUE;
	// Per-submit CPU lead tracking (4-slot ring matched to currentSubmitIndex & 3).
	@Unique private final long[] gauntlet$submitWaitEndNs = new long[4];
	@Unique private final long[] gauntlet$submitEnqueueNs = new long[4];
	@Unique private final boolean[] gauntlet$submitWasTick = new boolean[4];
	@Unique private final boolean[] gauntlet$submitReflexWaited = new boolean[4];
	@Unique private boolean gauntlet$currentFrameReflexWaited;
	/** Submits in flight for the current submit() call, chosen at its start. */
	@Unique private int gauntlet$waitDepth = SubmitDepth.VANILLA;
	/** Staging VkBuffer and offset of the last writeToBuffer copy. Render thread. */
	@Unique private final long[] gauntlet$stagedAt = new long[2];
	@Unique private long gauntlet$lastObservedArrivalId = Long.MIN_VALUE;
	@Unique private final long[] gauntlet$awaitBlockSubmitId = new long[]{-1L, -1L, -1L, -1L};
	@Unique private final long[] gauntlet$awaitBlockReturnNs = new long[4];
	// Lazy dynamic render-pass coalescing (defers vkCmdEndRenderingKHR across identical attachment passes).
	@Unique private VulkanRenderPass gauntlet$suspendedPass;
	@Unique private VulkanRenderPass gauntlet$pooledPass;
	@Unique private GpuTextureView gauntlet$suspendedColorView;
	@Unique private GpuTextureView gauntlet$suspendedDepthView;
	@Unique private RenderPass.RenderArea gauntlet$suspendedRenderArea;
	@Unique private boolean gauntlet$activeSingleColor;
	@Unique private GpuTextureView gauntlet$activeColorView;
	@Unique private GpuTextureView gauntlet$activeDepthView;
	@Unique private RenderPass.RenderArea gauntlet$activeRenderArea;
	// Render-thread persistent off-heap scratch structs for createRenderPass (eliminates per-pass
	// LWJGL VkRenderingAttachmentInfo$Buffer, VkRenderingInfo, VkRect2D wrapper allocations).
	@Unique private static final int GAUNTLET$MAX_CACHED_COLOR_ATTACHMENTS = 8;
	@Unique private static long gauntlet$rpScratchAddr;
	@Unique private static VkRect2D gauntlet$rpRect;
	@Unique private static VkRenderingInfo gauntlet$rpRenderingInfo;
	@Unique private static VkRenderingAttachmentInfo gauntlet$rpDepthAttachment;
	@Unique private static VkRenderingAttachmentInfo.Buffer[] gauntlet$rpColorBuffers;
	@Unique private static long gauntlet$rpColorBaseAddr;
	@Unique private static long gauntlet$rpDepthAddr;
	@Unique private static long gauntlet$rpInfoAddr;

	@Override
	public VulkanDevice gauntlet$device() {
		return device;
	}

	@Override
	public VkCommandBuffer gauntlet$commandBuffer() {
		gauntlet$finishSuspendedPass();
		gauntlet$graphicsReads.markUntracked();
		return commandBuffer();
	}

	@Override
	public void gauntlet$markTransferWrite() {
		gauntlet$markUntrackedTransfer();
	}

	@Override
	public void gauntlet$recordBufferTransferWrite(long buffer, long offset, long length) {
		if (!VulkanModernCapabilities.modernSyncActive()) {
			gauntlet$markUntrackedTransfer();
			return;
		}
		gauntlet$syncBeforeTransfer(-1L, 0L, buffer, offset, length, false);
	}

	@Override
	public void gauntlet$recordGraphicsBufferRead(long bufferHandle, long offset, long length) {
		gauntlet$graphicsReads.recordRead(bufferHandle, offset, length);
	}

	@Override
	public void gauntlet$markUntrackedGraphicsRead() {
		gauntlet$graphicsReads.markUntracked();
	}

	/**
	 * A transfer write whose destination is not recorded (texture copies, clears, mesh-arena
	 * uploads): the next transfer treats any target as a hazard and flushes instead of coalescing.
	 */
	@Unique
	private void gauntlet$markUntrackedTransfer() {
		gauntlet$transfers.markUntracked();
		gauntlet$pendingImageTransfer = true;
	}

	@Override
	public void gauntlet$flushBarriers() {
		boolean hadTransfer = gauntlet$transfers.pending();
		if (!hadTransfer && !gauntlet$pendingGraphics) {
			gauntlet$pendingImageTransfer = false;
			return;
		}
		if (currentCommandBuffer == null) {
			gauntlet$transfers.clear();
			gauntlet$graphicsReads.clear();
			gauntlet$pendingGraphics = false;
			gauntlet$pendingImageTransfer = false;
			return;
		}
		long srcStage = 0L;
		long srcAccess = 0L;
		boolean hadGraphics = gauntlet$pendingGraphics;
		boolean hadImageTransfer = gauntlet$pendingImageTransfer;
		if (hadTransfer) {
			srcStage |= GAUNTLET$STAGE_TRANSFER;
			srcAccess |= GAUNTLET$ACCESS_TRANSFER_WRITE;
			gauntlet$transfers.clear();
			gauntlet$pendingImageTransfer = false;
		}
		if (hadGraphics) {
			srcStage |= GAUNTLET$STAGE_ALL_GRAPHICS;
			srcAccess |= GAUNTLET$ACCESS_GRAPHICS_WRITE;
			gauntlet$pendingGraphics = false;
			gauntlet$graphicsReads.clear();
		}
		long dstStage = GAUNTLET$STAGE_ALL_GRAPHICS | GAUNTLET$STAGE_DRAW_INDIRECT | GAUNTLET$STAGE_COMPUTE | GAUNTLET$STAGE_TRANSFER;
		if (VulkanModernCapabilities.get().meshShaderEnabled()) {
			dstStage |= GAUNTLET$STAGE_MESH | (VulkanModernCapabilities.get().taskShaderEnabled() ? GAUNTLET$STAGE_TASK : 0L);
		}
		long dstAccess = (hadGraphics || hadImageTransfer) ? GAUNTLET$ACCESS_ALL_CONSUMERS : GAUNTLET$ACCESS_TRANSFER_CONSUMERS;
		gauntlet$emitBarrier(currentCommandBuffer, srcStage, srcAccess, dstStage, dstAccess);
	}

	@Override
	public void gauntlet$barrierComputeToMeshDraw() {
		VkCommandBuffer cmd = commandBuffer();
		long dstStage = GAUNTLET$STAGE_DRAW_INDIRECT | GAUNTLET$STAGE_MESH
			| (VulkanModernCapabilities.get().taskShaderEnabled() ? GAUNTLET$STAGE_TASK : 0L);
		long dstAccess = KHRSynchronization2.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT_KHR
			| KHRSynchronization2.VK_ACCESS_2_SHADER_STORAGE_READ_BIT_KHR;
		gauntlet$emitBarrier(cmd, GAUNTLET$STAGE_COMPUTE, KHRSynchronization2.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT_KHR,
			dstStage, dstAccess);
	}

	@Unique
	private void gauntlet$flushGraphicsOnly() {
		if (!gauntlet$pendingGraphics || currentCommandBuffer == null) {
			gauntlet$pendingGraphics = false;
			gauntlet$graphicsReads.clear();
			return;
		}
		gauntlet$pendingGraphics = false;
		gauntlet$graphicsReads.clear();
		long dstStage = GAUNTLET$STAGE_ALL_GRAPHICS | GAUNTLET$STAGE_DRAW_INDIRECT | GAUNTLET$STAGE_TRANSFER | GAUNTLET$STAGE_COMPUTE;
		if (VulkanModernCapabilities.get().meshShaderEnabled()) {
			dstStage |= GAUNTLET$STAGE_MESH | (VulkanModernCapabilities.get().taskShaderEnabled() ? GAUNTLET$STAGE_TASK : 0L);
		}
		gauntlet$emitBarrier(currentCommandBuffer, GAUNTLET$STAGE_ALL_GRAPHICS, GAUNTLET$ACCESS_GRAPHICS_WRITE,
			dstStage, GAUNTLET$ACCESS_ALL_CONSUMERS);
	}

	/** Render-thread-only scratch block (lazily allocated); 0 off the render thread or after destroy. */
	@Unique
	private long gauntlet$scratch() {
		long scratch = gauntlet$scratch;
		if (scratch != 0L || !RenderSystem.isOnRenderThread()) {
			return scratch;
		}
		scratch = MemoryUtil.nmemCalloc(1, GAUNTLET$SCRATCH_SIZE);
		if (scratch == 0L) {
			return 0L;
		}
		long dep = scratch + GAUNTLET$DEP_OFFSET;
		MemoryUtil.memPutInt(scratch + VkMemoryBarrier2.STYPE, KHRSynchronization2.VK_STRUCTURE_TYPE_MEMORY_BARRIER_2_KHR);
		MemoryUtil.memPutInt(dep + VkDependencyInfo.STYPE, KHRSynchronization2.VK_STRUCTURE_TYPE_DEPENDENCY_INFO_KHR);
		MemoryUtil.memPutInt(dep + VkDependencyInfo.MEMORYBARRIERCOUNT, 1);
		MemoryUtil.memPutAddress(dep + VkDependencyInfo.PMEMORYBARRIERS, scratch);
		gauntlet$scratch = scratch;
		return scratch;
	}

	@Unique
	private void gauntlet$emitBarrier(VkCommandBuffer cmd, long srcStage, long srcAccess, long dstStage, long dstAccess) {
		long scratch = gauntlet$scratch();
		if (scratch != 0L) {
			MemoryUtil.memPutLong(scratch + VkMemoryBarrier2.SRCSTAGEMASK, srcStage);
			MemoryUtil.memPutLong(scratch + VkMemoryBarrier2.SRCACCESSMASK, srcAccess);
			MemoryUtil.memPutLong(scratch + VkMemoryBarrier2.DSTSTAGEMASK, dstStage);
			MemoryUtil.memPutLong(scratch + VkMemoryBarrier2.DSTACCESSMASK, dstAccess);
			KHRSynchronization2.nvkCmdPipelineBarrier2KHR(cmd, scratch + GAUNTLET$DEP_OFFSET);
			return;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkMemoryBarrier2.Buffer barrier = VkMemoryBarrier2.calloc(1, stack)
				.sType$Default()
				.srcStageMask(srcStage)
				.srcAccessMask(srcAccess)
				.dstStageMask(dstStage)
				.dstAccessMask(dstAccess);
			VkDependencyInfo dep = VkDependencyInfo.calloc(stack)
				.sType$Default()
				.pMemoryBarriers(barrier);
			KHRSynchronization2.vkCmdPipelineBarrier2KHR(cmd, dep);
		}
	}

	/** Current {@code submitSemaphore} counter value, or -1 on failure. */
	@Unique
	private long gauntlet$querySubmitCounter() {
		long scratch = gauntlet$scratch();
		if (scratch != 0L) {
			long pValue = scratch + GAUNTLET$SEM_VALUE_OFFSET;
			int res = VK12.nvkGetSemaphoreCounterValue(device.vkDevice(), submitSemaphore, pValue);
			return res == VK12.VK_SUCCESS ? MemoryUtil.memGetLong(pValue) : -1L;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			LongBuffer pVal = stack.callocLong(1);
			int res = VK12.vkGetSemaphoreCounterValue(device.vkDevice(), submitSemaphore, pVal);
			return res == VK12.VK_SUCCESS ? pVal.get(0) : -1L;
		}
	}

	// --- Lazy dynamic render-pass coalescing & barrier flush ---

	@Unique
	private void gauntlet$finishSuspendedPass() {
		VulkanRenderPass suspended = gauntlet$suspendedPass;
		if (suspended == null) {
			return;
		}
		gauntlet$suspendedPass = null;
		gauntlet$suspendedColorView = null;
		gauntlet$suspendedDepthView = null;
		gauntlet$suspendedRenderArea = null;
		if (currentCommandBuffer != null) {
			KHRDynamicRendering.vkCmdEndRenderingKHR(currentCommandBuffer);
			device.instance().debug().endDebugGroup(currentCommandBuffer);
		}
		if (suspended instanceof VulkanRenderPassBridge bridge) {
			if (gauntlet$pooledPass == null && RenderSystem.isOnRenderThread() && bridge.gauntlet$canPool()) {
				bridge.gauntlet$parkForPool();
				gauntlet$pooledPass = suspended;
			} else {
				bridge.gauntlet$releaseBindings();
			}
		}
		gauntlet$pendingGraphics = true;
	}

	@Unique
	private static boolean gauntlet$ensureRenderPassScratch() {
		if (gauntlet$rpScratchAddr != 0L) {
			return true;
		}
		int rectSize = (VkRect2D.SIZEOF + 15) & ~15;
		int infoSize = (VkRenderingInfo.SIZEOF + 15) & ~15;
		int attSize = (VkRenderingAttachmentInfo.SIZEOF + 15) & ~15;
		int colorBytes = VkRenderingAttachmentInfo.SIZEOF * GAUNTLET$MAX_CACHED_COLOR_ATTACHMENTS;
		long total = rectSize + infoSize + attSize + colorBytes;
		long addr = MemoryUtil.nmemCalloc(1L, total);
		if (addr == 0L) {
			return false;
		}
		long infoAddr = addr + rectSize;
		long depthAddr = infoAddr + infoSize;
		long colorAddr = depthAddr + attSize;
		gauntlet$rpRect = VkRect2D.create(addr);
		gauntlet$rpRenderingInfo = VkRenderingInfo.create(infoAddr);
		gauntlet$rpDepthAttachment = VkRenderingAttachmentInfo.create(depthAddr);
		VkRenderingAttachmentInfo.Buffer[] bufs = new VkRenderingAttachmentInfo.Buffer[GAUNTLET$MAX_CACHED_COLOR_ATTACHMENTS + 1];
		for (int i = 1; i <= GAUNTLET$MAX_CACHED_COLOR_ATTACHMENTS; i++) {
			bufs[i] = VkRenderingAttachmentInfo.create(colorAddr, i);
		}
		gauntlet$rpInfoAddr = infoAddr;
		gauntlet$rpDepthAddr = depthAddr;
		gauntlet$rpColorBaseAddr = colorAddr;
		gauntlet$rpColorBuffers = bufs;
		gauntlet$rpScratchAddr = addr;
		return true;
	}

	@Redirect(
		method = "createRenderPass",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkRect2D;calloc(Lorg/lwjgl/system/MemoryStack;)Lorg/lwjgl/vulkan/VkRect2D;")
	)
	private VkRect2D gauntlet$reuseRenderPassRect(MemoryStack stack) {
		if (RenderSystem.isOnRenderThread() && gauntlet$ensureRenderPassScratch()) {
			MemoryUtil.memSet(gauntlet$rpScratchAddr, 0, VkRect2D.SIZEOF);
			return gauntlet$rpRect;
		}
		return VkRect2D.calloc(stack);
	}

	@Redirect(
		method = "createRenderPass",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkRenderingAttachmentInfo;calloc(ILorg/lwjgl/system/MemoryStack;)Lorg/lwjgl/vulkan/VkRenderingAttachmentInfo$Buffer;")
	)
	private VkRenderingAttachmentInfo.Buffer gauntlet$reuseColorAttachments(int capacity, MemoryStack stack) {
		if (capacity >= 1 && capacity <= GAUNTLET$MAX_CACHED_COLOR_ATTACHMENTS
			&& RenderSystem.isOnRenderThread() && gauntlet$ensureRenderPassScratch()) {
			MemoryUtil.memSet(gauntlet$rpColorBaseAddr, 0, (long) capacity * VkRenderingAttachmentInfo.SIZEOF);
			VkRenderingAttachmentInfo.Buffer buf = gauntlet$rpColorBuffers[capacity];
			buf.position(0).limit(capacity);
			return buf;
		}
		return VkRenderingAttachmentInfo.calloc(capacity, stack);
	}

	@Redirect(
		method = "createRenderPass",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkRenderingInfo;calloc(Lorg/lwjgl/system/MemoryStack;)Lorg/lwjgl/vulkan/VkRenderingInfo;")
	)
	private VkRenderingInfo gauntlet$reuseRenderingInfo(MemoryStack stack) {
		if (RenderSystem.isOnRenderThread() && gauntlet$ensureRenderPassScratch()) {
			MemoryUtil.memSet(gauntlet$rpInfoAddr, 0, VkRenderingInfo.SIZEOF);
			return gauntlet$rpRenderingInfo;
		}
		return VkRenderingInfo.calloc(stack);
	}

	@Redirect(
		method = "createRenderPass",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkRenderingAttachmentInfo;calloc(Lorg/lwjgl/system/MemoryStack;)Lorg/lwjgl/vulkan/VkRenderingAttachmentInfo;")
	)
	private VkRenderingAttachmentInfo gauntlet$reuseDepthAttachment(MemoryStack stack) {
		if (RenderSystem.isOnRenderThread() && gauntlet$ensureRenderPassScratch()) {
			MemoryUtil.memSet(gauntlet$rpDepthAddr, 0, VkRenderingAttachmentInfo.SIZEOF);
			return gauntlet$rpDepthAttachment;
		}
		return VkRenderingAttachmentInfo.calloc(stack);
	}

	@Redirect(
		method = "createRenderPass",
		at = @At(value = "NEW", target = "com/mojang/blaze3d/vulkan/VulkanRenderPass")
	)
	private VulkanRenderPass gauntlet$reusePooledPass(
		VulkanDevice dev,
		VulkanCommandEncoder enc,
		VkCommandBuffer cmdBuf,
		CheckpointExtension.CheckpointStorage cpStorage,
		RenderPass.RenderArea area,
		int outWidth,
		int outHeight,
		boolean depth,
		Supplier<String> label
	) {
		VulkanRenderPass pooled = gauntlet$pooledPass;
		if (pooled != null && RenderSystem.isOnRenderThread()) {
			gauntlet$pooledPass = null;
			if (pooled instanceof VulkanRenderPassBridge bridge
				&& bridge.gauntlet$tryReinit(dev, enc, cmdBuf, cpStorage, area, outWidth, outHeight, depth, label)) {
				return pooled;
			}
			if (pooled instanceof VulkanRenderPassBridge bridge) {
				bridge.gauntlet$releaseBindings();
			}
		}
		return new VulkanRenderPass(dev, enc, cmdBuf, cpStorage, area, outWidth, outHeight, depth, label);
	}

	// Keep the wrappers small so HotSpot can inline the continuation. Resuming a pass
	// needs neither a cancellable callback nor an argument array for the vanilla call.
	@WrapMethod(method = "createRenderPass")
	private RenderPassBackend gauntlet$openPass(RenderPassDescriptor descriptor, Operation<RenderPassBackend> original) {
		VulkanRenderPass resumed = gauntlet$coalesceOrFlushBeforeRenderPass(descriptor);
		if (resumed != null) {
			return resumed;
		}
		RenderPassBackend pass = original.call(descriptor);
		if (!(pass instanceof VulkanRenderPassBridge)) {
			gauntlet$graphicsReads.markUntracked();
		}
		return pass;
	}

	@Unique
	private VulkanRenderPass gauntlet$coalesceOrFlushBeforeRenderPass(RenderPassDescriptor descriptor) {
		List<RenderPassDescriptor.Attachment<java.util.Optional<org.joml.Vector4fc>>> colors = descriptor.colorAttachments();
		boolean singleColor = colors != null && colors.size() == 1
			&& colors.get(0) != null && colors.get(0).textureView() != null;
		GpuTextureView cView = singleColor ? colors.get(0).textureView() : null;
		boolean cNoClear = singleColor && colors.get(0).clearValue().isEmpty();
		RenderPassDescriptor.Attachment<java.util.OptionalDouble> dAtt = descriptor.depthAttachment();
		GpuTextureView dView = dAtt != null ? dAtt.textureView() : null;
		boolean dNoClear = dAtt == null || dAtt.clearValue().isEmpty();
		RenderPass.RenderArea area = RenderPlatform.renderArea(descriptor);

		VulkanRenderPass suspended = gauntlet$suspendedPass;
		if (suspended != null) {
			if (!gauntlet$transfers.pending() && singleColor && cNoClear && dNoClear
				&& cView == gauntlet$suspendedColorView
				&& dView == gauntlet$suspendedDepthView
				&& Objects.equals(area, gauntlet$suspendedRenderArea)
				&& currentCommandBuffer != null) {
				gauntlet$suspendedPass = null;
				gauntlet$suspendedColorView = null;
				gauntlet$suspendedDepthView = null;
				gauntlet$suspendedRenderArea = null;
				currentRenderPass = suspended;
				gauntlet$activeSingleColor = true;
				gauntlet$activeColorView = cView;
				gauntlet$activeDepthView = dView;
				gauntlet$activeRenderArea = area;
				if (suspended instanceof VulkanRenderPassBridge bridge) {
					bridge.gauntlet$prepareForReuse();
				}
				if (VulkanDiagTracker.ENABLED) {
					VulkanDiagTracker.recordRenderPass(true);
				}
				return suspended;
			}
			gauntlet$finishSuspendedPass();
		}
		if (VulkanDiagTracker.ENABLED) {
			VulkanDiagTracker.recordRenderPass(false);
		}
		gauntlet$activeSingleColor = singleColor;
		gauntlet$activeColorView = cView;
		gauntlet$activeDepthView = dView;
		gauntlet$activeRenderArea = area;
		gauntlet$flushBarriers();
		return null;
	}

	@Inject(method = "endCommandBuffer", at = @At("HEAD"))
	private void gauntlet$flushBeforeEndCommandBuffer(CallbackInfo ci) {
		gauntlet$finishSuspendedPass();
		gauntlet$flushBarriers();
	}

	@Inject(method = {"waitSemaphore", "signalSemaphore", "execute", "writeTimestamp"}, at = @At("HEAD"))
	private void gauntlet$finishSuspendedBeforeQueueOp(CallbackInfo ci) {
		gauntlet$finishSuspendedPass();
	}

	/**
	 * MC 26.2 {@code VulkanGpuTexture.<init>} records an {@code UNDEFINED -> GENERAL} image layout
	 * barrier directly onto {@code textureInitCommandBuffer()} (which delegates to {@code commandBuffer()}).
	 * End any lazily suspended dynamic render pass first so the barrier is never recorded illegally
	 * inside an open {@code vkCmdBeginRenderingKHR} (VUID-vkCmdPipelineBarrier-renderPass-06189).
	 */
	@Inject(method = "textureInitCommandBuffer", at = @At("HEAD"), require = 0)
	private void gauntlet$finishSuspendedBeforeTextureInit(CallbackInfoReturnable<VkCommandBuffer> cir) {
		gauntlet$finishSuspendedPass();
	}

	/**
	 * One allocation-free hook on every {@code commandBuffer()} return: NVIDIA Reflex marks the
	 * frame's first recorded command buffer (simulation end / render submit start), then the
	 * emulated Reflex writes its frame-start GPU timestamp.
	 */
	@ModifyReturnValue(method = "commandBuffer", at = @At("RETURN"))
	private VkCommandBuffer gauntlet$onCommandBuffer(VkCommandBuffer cmd) {
		VulkanNativeLowLatency.onRenderStart();
		gauntlet$writeFrameStartTimestamp(cmd);
		return cmd;
	}

	@Unique
	private void gauntlet$writeFrameStartTimestamp(VkCommandBuffer cmd) {
		if (gauntlet$tsStartWritten || gauntlet$tsUnsupported) {
			return;
		}
		if (GauntletCommon.config().backendVulkanLowLatency != GauntletConfig.VulkanLowLatencyMode.REFLEX
			|| VulkanLowLatencyRuntime.driverPacesFrame()) {
			// Only the emulated Reflex and capped frames read these timestamps. Drivers time frames themselves.
			return;
		}
		if (cmd == null) {
			return;
		}
		long pool = gauntlet$ensureTimestampPool();
		if (pool == 0L) {
			return;
		}
		int slot = (int) (currentSubmitIndex & 3L);
		if (gauntlet$tsSlotSubmit[slot] > completedSubmitIndex) {
			return;
		}
		int qStart = slot * 2;
		VK12.vkResetQueryPool(device.vkDevice(), pool, qStart, 2);
		KHRSynchronization2.vkCmdWriteTimestamp2KHR(
			cmd, KHRSynchronization2.VK_PIPELINE_STAGE_2_TOP_OF_PIPE_BIT_KHR, pool, qStart);
		gauntlet$tsStartWritten = true;
		gauntlet$tsEndWritten[slot] = false;
		gauntlet$tsSlotSubmit[slot] = currentSubmitIndex;
	}

	@Override
	public void gauntlet$writeFrameEndTimestamp(VkCommandBuffer cmd) {
		if (!gauntlet$tsStartWritten || gauntlet$tsPool == 0L || cmd == null) {
			return;
		}
		int slot = (int) (currentSubmitIndex & 3L);
		KHRSynchronization2.vkCmdWriteTimestamp2KHR(
			cmd, KHRSynchronization2.VK_PIPELINE_STAGE_2_BOTTOM_OF_PIPE_BIT_KHR, gauntlet$tsPool, slot * 2 + 1);
		gauntlet$tsEndWritten[slot] = true;
		gauntlet$tsStartWritten = false;
	}

	@Unique
	private long gauntlet$ensureTimestampPool() {
		if (gauntlet$tsPool != 0L || gauntlet$tsUnsupported) {
			return gauntlet$tsPool;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkPhysicalDevice physDev = device.vkDevice().getPhysicalDevice();
			VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.calloc(stack);
			VK10.vkGetPhysicalDeviceProperties(physDev, props);
			float period = props.limits().timestampPeriod();
			if (period <= 0.0f || !Float.isFinite(period)) {
				gauntlet$tsUnsupported = true;
				return 0L;
			}
			IntBuffer pCount = stack.callocInt(1);
			VK10.vkGetPhysicalDeviceQueueFamilyProperties(physDev, pCount, null);
			int count = pCount.get(0);
			int family = device.graphicsQueue().queueFamilyIndex();
			if (family < 0 || family >= count) {
				gauntlet$tsUnsupported = true;
				return 0L;
			}
			VkQueueFamilyProperties.Buffer qProps = VkQueueFamilyProperties.calloc(count, stack);
			VK10.vkGetPhysicalDeviceQueueFamilyProperties(physDev, pCount, qProps);
			if (family >= pCount.get(0) || qProps.get(family).timestampValidBits() == 0) {
				gauntlet$tsUnsupported = true;
				return 0L;
			}
			VkQueryPoolCreateInfo ci = VkQueryPoolCreateInfo.calloc(stack)
				.sType$Default()
				.queryType(VK10.VK_QUERY_TYPE_TIMESTAMP)
				.queryCount(8);
			LongBuffer pPool = stack.callocLong(1);
			int res = VK12.vkCreateQueryPool(device.vkDevice(), ci, null, pPool);
			if (res != VK10.VK_SUCCESS || pPool.get(0) == 0L) {
				gauntlet$tsUnsupported = true;
				return 0L;
			}
			gauntlet$tsPool = pPool.get(0);
			gauntlet$timestampPeriod = period;
			VK12.vkResetQueryPool(device.vkDevice(), gauntlet$tsPool, 0, 8);
			return gauntlet$tsPool;
		} catch (Throwable ignored) {
			gauntlet$tsUnsupported = true;
			return 0L;
		}
	}

	@Inject(method = "submit", at = @At("HEAD"))
	private void gauntlet$diagSubmitStart(CallbackInfo ci) {
		gauntlet$finishSuspendedPass();
		VulkanLowLatencyRuntime.registerEncoder(this);
		// Fallback end timestamp if a frame submitted without blitFromTexture (e.g. minimized/headless).
		if (gauntlet$tsStartWritten) {
			if (gauntlet$tsPool != 0L && currentCommandBuffer != null) {
				int slot = (int) (currentSubmitIndex & 3L);
				KHRSynchronization2.vkCmdWriteTimestamp2KHR(
					currentCommandBuffer,
					KHRSynchronization2.VK_PIPELINE_STAGE_2_BOTTOM_OF_PIPE_BIT_KHR,
					gauntlet$tsPool,
					slot * 2 + 1
				);
				gauntlet$tsEndWritten[slot] = true;
			}
			gauntlet$tsStartWritten = false;
		}
		int slot = (int) (currentSubmitIndex & 3L);
		long nowNs = System.nanoTime();
		// Measure full CPU lead from post-Reflex pre-pollEvents() timestamp so pollEvents() duration
		// is included in cpuLeadNs and Reflex does not systematically wake late.
		long pollInputNs = GauntletPacerRuntime.runPollInputNs();
		gauntlet$submitWaitEndNs[slot] = pollInputNs > 0L ? pollInputNs : GauntletPacerRuntime.frameWorkStartNs();
		gauntlet$submitEnqueueNs[slot] = nowNs;
		gauntlet$submitWasTick[slot] = GauntletPacerRuntime.frameHadGameTick();
		gauntlet$submitReflexWaited[slot] = gauntlet$currentFrameReflexWaited;
		gauntlet$waitDepth = SubmitDepth.select(
			GauntletCommon.config().backendVulkanThroughputQueue,
			VulkanModernCapabilities.modernSyncActive()
				&& VulkanAsyncPresenter.isDeepPipeline()
				&& GauntletCommon.config().backendVulkanLowLatency != GauntletConfig.VulkanLowLatencyMode.ULTRA
				&& GauntletPacerRuntime.isUncappedThroughputFrame(),
			gauntlet$currentFrameReflexWaited);
		gauntlet$currentFrameReflexWaited = false;
		if (VulkanDiagTracker.ENABLED) {
			gauntlet$submitStartNs = nowNs;
		}
	}

	@Unique
	private void gauntlet$publishSubmitArrival(long submitIndex, boolean prevDoneFallback) {
		if (submitIndex <= 0L || submitIndex == gauntlet$lastObservedArrivalId) {
			return;
		}
		long arriveNs = VulkanAsyncPresenter.submitArrivalNs(submitIndex);
		int slot = (int) (submitIndex & 3L);
		boolean estimated = false;
		if (arriveNs <= 0L) {
			long enq = gauntlet$submitEnqueueNs[slot];
			if (enq <= 0L) {
				return;
			}
			// Replaced in place next frame once the worker publishes the measured timestamp.
			arriveNs = VulkanLowLatencyRuntime.controller().provisionalArrivalNs(enq);
			estimated = true;
		} else {
			gauntlet$lastObservedArrivalId = submitIndex;
		}
		int prevSlot = (int) ((submitIndex - 1L) & 3L);
		long awaitRetNs = gauntlet$awaitBlockSubmitId[prevSlot] == (submitIndex - 1L)
			? gauntlet$awaitBlockReturnNs[prevSlot]
			: 0L;
		VulkanLowLatencyRuntime.controller().observeSubmitArrival(
			submitIndex,
			arriveNs,
			estimated,
			gauntlet$submitWaitEndNs[slot],
			gauntlet$submitWasTick[slot],
			awaitRetNs,
			prevDoneFallback
		);
	}

	@Unique
	private boolean gauntlet$isSubmitCompleteNonBlocking(long submitIndex) {
		if (completedSubmitIndex >= submitIndex) {
			return true;
		}
		if (!VulkanAsyncPresenter.isSubmitted(submitIndex)) {
			return false;
		}
		long completed = gauntlet$querySubmitCounter();
		if (completed > completedSubmitIndex) {
			completedSubmitIndex = completed;
		}
		return completedSubmitIndex >= submitIndex;
	}

	@Override
	public boolean gauntlet$awaitPreFrameLowLatency(GauntletConfig.VulkanLowLatencyMode mode, boolean nextFrameIsTick) {
		long lastSubmit = currentSubmitIndex - 1L;
		if (lastSubmit <= 0L) {
			return false;
		}
		if (mode == GauntletConfig.VulkanLowLatencyMode.ULTRA) {
			boolean waited = false;
			if (!gauntlet$isSubmitCompleteNonBlocking(lastSubmit)) {
				awaitSubmitCompletion(lastSubmit, 5_000_000_000L);
				waited = true;
			}
			if (VulkanAsyncPresenter.awaitPresentDone()) {
				waited = true;
			}
			return waited;
		}
		if (mode != GauntletConfig.VulkanLowLatencyMode.REFLEX) {
			return false;
		}
		VulkanReflexController ctrl = VulkanLowLatencyRuntime.controller();
		// Publish previous frame's worker vkQueueSubmit2KHR arrival timestamp (and earlier frame if worker just finished).
		if (lastSubmit > 1L && gauntlet$lastObservedArrivalId < lastSubmit - 1L) {
			gauntlet$publishSubmitArrival(lastSubmit - 1L, true);
		}
		boolean prevDone = gauntlet$isSubmitCompleteNonBlocking(lastSubmit);
		gauntlet$publishSubmitArrival(lastSubmit, prevDone);

		long now = System.nanoTime();
		long waitNs = ctrl.computePreInputWaitNs(now, nextFrameIsTick, prevDone);
		long untilTickNs = GauntletPacerRuntime.timeToNextTickNs();
		if (waitNs > 0L && untilTickNs < Long.MAX_VALUE) {
			// Never let Reflex pre-input wait cross a 20 Hz simulation tick deadline.
			long maxSafeWaitNs = Math.max(0L, untilTickNs - 250_000L);
			if (waitNs > maxSafeWaitNs) {
				waitNs = maxSafeWaitNs;
			}
		}
		if (waitNs <= 0L) {
			gauntlet$currentFrameReflexWaited = false;
			return false;
		}
		gauntlet$currentFrameReflexWaited = true;
		long deadline = now + waitNs;
		// Only park when wait comfortably exceeds measured Windows timer wake overshoot; high-FPS
		// sub-millisecond waits spin cleanly with zero OS oversleep and instant GPU-done early exit.
		long overshootNs = Math.max(250_000L, GauntletPacerRuntime.pacer().adaptiveOvershootMicros() * 1_000L);
		long parkFloorNs = Math.max(1_200_000L, overshootNs + 600_000L);
		boolean completed = false;
		if (waitNs > parkFloorNs) {
			long parkReqNs = waitNs - overshootNs - 350_000L;
			long parkStartNs = System.nanoTime();
			Win32DisplayRuntime.parkNanos(parkReqNs);
			GauntletPacerRuntime.pacer().observeParkOvershoot(parkReqNs, System.nanoTime() - parkStartNs);
			completed = gauntlet$isSubmitCompleteNonBlocking(lastSubmit);
		}
		long lastPollNs = System.nanoTime();
		int spins = 0;
		while (!completed) {
			long cur = System.nanoTime();
			if (cur >= deadline) {
				break;
			}
			if (cur - lastPollNs >= 25_000L) {
				lastPollNs = cur;
				completed = gauntlet$isSubmitCompleteNonBlocking(lastSubmit);
			}
			Thread.onSpinWait();
			if ((++spins & 7) == 0) {
				Thread.onSpinWait();
			}
		}
		if (completed) ctrl.observeGpuCompletion();
		if (VulkanDiagTracker.ENABLED) {
			VulkanDiagTracker.recordReflexWait(System.nanoTime() - now);
		}
		return true;
	}

	/**
	 * Hands {@code vkQueueSubmit2KHR} to the FIFO {@link VulkanAsyncPresenter} worker. At this
	 * point {@code currentSubmitIndex} is still the timeline value this submission signals.
	 */
	@WrapOperation(
		method = "submit",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vulkan/VulkanQueue$Submission;close()V")
	)
	private void gauntlet$asyncQueueSubmit(VulkanQueue.Submission submission, Operation<Void> original) {
		if (VulkanAsyncPresenter.isAsyncSubmitEnabled()) {
			VulkanAsyncPresenter.enqueueSubmit(submission, currentSubmitIndex);
			return;
		}
		VulkanAsyncPresenter.awaitIdle();
		original.call(submission);
		VulkanAsyncPresenter.recordDirectSubmitArrival(currentSubmitIndex, System.nanoTime());
	}

	@Inject(method = "submit", at = @At("RETURN"))
	private void gauntlet$diagSubmitEnd(CallbackInfo ci) {
		VulkanNativeLowLatency.onRenderSubmitted();
		if (gauntlet$tsPool != 0L) {
			// submit() just waited for this timeline value before recycling the command pool.
			long retiredSubmit = currentSubmitIndex - gauntlet$waitDepth;
			if (retiredSubmit > 0L) {
				int readySlot = (int) (retiredSubmit & 3L);
				if (gauntlet$tsEndWritten[readySlot] && gauntlet$tsSlotSubmit[readySlot] == retiredSubmit
					&& retiredSubmit <= completedSubmitIndex) {
					gauntlet$tsEndWritten[readySlot] = false;
					long scratch = gauntlet$scratch();
					if (scratch != 0L) {
						long tsAddr = scratch + GAUNTLET$TS_OFFSET;
						int res = VK12.nvkGetQueryPoolResults(
							device.vkDevice(), gauntlet$tsPool, readySlot * 2, 2, 16L, tsAddr, 8L,
							VK10.VK_QUERY_RESULT_64_BIT);
						if (res == VK10.VK_SUCCESS) {
							long t0 = MemoryUtil.memGetLong(tsAddr);
							long t1 = MemoryUtil.memGetLong(tsAddr + 8L);
							if (t1 > t0) {
								double period = (double) gauntlet$timestampPeriod;
								long startTicks = t0;
								long gpuIdleNs = 0L;
								if (gauntlet$lastRetiredSubmitId == retiredSubmit - 1L) {
									if (t0 > gauntlet$lastRetiredEndTicks) {
										gpuIdleNs = Math.round((t0 - gauntlet$lastRetiredEndTicks) * period);
									} else if (gauntlet$lastRetiredEndTicks > t0) {
										// TOP_OF_PIPE can stamp before the previous frame finishes; clamp busy to non-overlapping execution.
										startTicks = gauntlet$lastRetiredEndTicks;
									}
								}
								gauntlet$lastRetiredEndTicks = t1;
								gauntlet$lastRetiredSubmitId = retiredSubmit;
								if (t1 > startTicks) {
									long gpuBusyNs = Math.round((t1 - startTicks) * period);
									VulkanReflexController ctrl = VulkanLowLatencyRuntime.controller();
									ctrl.observeHardwareGpuSample(
										gpuBusyNs, gpuIdleNs, gauntlet$submitReflexWaited[readySlot], System.nanoTime());
									if (VulkanDiagTracker.ENABLED) {
										VulkanDiagTracker.recordReflexGpu(gpuBusyNs, gpuIdleNs, ctrl.marginNs());
									}
								}
							}
						}
					}
				}
			}
		}
		if (VulkanDiagTracker.ENABLED) {
			VulkanDiagTracker.recordSubmit(System.nanoTime() - gauntlet$submitStartNs);
		}
	}

	/** {@code destroy()} closes the submission + waits the queue; {@code getTimestampNow()} submits directly. */
	@Inject(method = "destroy", at = @At("HEAD"))
	private void gauntlet$drainAsyncQueueOnDestroy(CallbackInfo ci) {
		gauntlet$finishSuspendedPass();
		VulkanLowLatencyRuntime.unregisterEncoder(this);
		VulkanAsyncPresenter.awaitIdle();
		VulkanAsyncPresenter.resetSubmittedIndex();
	}

	@Inject(method = "getTimestampNow", at = @At("HEAD"))
	private void gauntlet$drainAsyncQueueOnTimestamp(CallbackInfoReturnable<Long> cir) {
		gauntlet$finishSuspendedPass();
		VulkanAsyncPresenter.awaitIdle();
	}

	@Inject(method = "destroy", at = @At("TAIL"))
	private void gauntlet$freeScratch(CallbackInfo ci) {
		VulkanRenderPass pooled = gauntlet$pooledPass;
		if (pooled != null) {
			gauntlet$pooledPass = null;
			if (pooled instanceof VulkanRenderPassBridge bridge) {
				bridge.gauntlet$releaseBindings();
			}
		}
		gauntlet$cachedFence = null;
		gauntlet$cachedFenceSubmitIndex = -1L;
		long pool = gauntlet$tsPool;
		if (pool != 0L) {
			gauntlet$tsPool = 0L;
			VK12.vkDestroyQueryPool(device.vkDevice(), pool, null);
		}
		long scratch = gauntlet$scratch;
		if (scratch != 0L) {
			gauntlet$scratch = 0L;
			MemoryUtil.nmemFree(scratch);
		}
		if (RenderSystem.isOnRenderThread()) {
			VulkanDescriptorPlan.clearRenderThreadCache();
		}
	}

	@Override
	public boolean gauntlet$awaitSubmitCompletion(long submitIndex, long timeoutNs) {
		return awaitSubmitCompletion(submitIndex, timeoutNs);
	}

	@Override
	public long gauntlet$currentSubmitIndex() {
		return currentSubmitIndex;
	}

	@Override
	public long gauntlet$completedSubmitIndex() {
		return completedSubmitIndex;
	}

	@Override
	public long gauntlet$pollCompletedSubmitIndex() {
		// A submit still queued on the async worker cannot have completed.
		long completed = gauntlet$querySubmitCounter();
		if (completed > completedSubmitIndex) {
			completedSubmitIndex = completed;
		}
		return completedSubmitIndex;
	}

	@Override
	public long gauntlet$submitWaitDepth() {
		return gauntlet$waitDepth;
	}

	/**
	 * @author Gauntlet
	 * @reason Shares one {@link VulkanSharedFence} per {@code currentSubmitIndex} on the render
	 *         thread across all {@code StagedVertexBuffer$GpuBufferPool.endFrame()} calls within a
	 *         frame (~2.1 MB / 6 s saved).
	 */
	@Overwrite
	public GpuFence createFence() {
		long idx = this.currentSubmitIndex;
		if (RenderSystem.isOnRenderThread()) {
			VulkanSharedFence cached = this.gauntlet$cachedFence;
			if (cached != null && this.gauntlet$cachedFenceSubmitIndex == idx) {
				return cached;
			}
			VulkanSharedFence fresh = new VulkanSharedFence(this, idx);
			this.gauntlet$cachedFence = fresh;
			this.gauntlet$cachedFenceSubmitIndex = idx;
			return fresh;
		}
		return new VulkanSharedFence(this, idx);
	}

	/**
	 * @author Gauntlet
	 * @reason Zero-allocation timeline semaphore poll/wait (eliminates ~42.8 MB of
	 *         CallbackInfoReturnable allocations from 50-150x/frame buffer-pool fence polls,
	 *         coalesces zero-timeout queries per submit, and synchronizes with VulkanAsyncPresenter).
	 */
	@Overwrite
	private boolean awaitSubmitCompletion(long submitIndex, long timeoutNs) {
		long waitStartNs = VulkanDiagTracker.ENABLED ? System.nanoTime() : 0L;
		if (completedSubmitIndex >= submitIndex) {
			return true;
		}
		if (submitIndex >= currentSubmitIndex) {
			if (timeoutNs == 0L) {
				return false;
			}
			throw new IllegalStateException("Cannot wait on a fence for the current submit");
		}
		if (timeoutNs != 0L) {
			// Never wait on a timeline value whose vkQueueSubmit2KHR is still queued on the worker.
			VulkanAsyncPresenter.awaitSubmitted(submitIndex);
			// N-2 has usually retired already: one counter query skips MemoryStack + vkWaitSemaphores.
			long completed = gauntlet$querySubmitCounter();
			if (completed > completedSubmitIndex) {
				completedSubmitIndex = completed;
			}
			if (completedSubmitIndex >= submitIndex) {
				if (VulkanDiagTracker.ENABLED) {
					VulkanDiagTracker.recordWaitSem(System.nanoTime() - waitStartNs);
				}
				return true;
			}
		} else {
			if (!VulkanAsyncPresenter.isSubmitted(submitIndex)) {
				return false;
			}
			if (VulkanModernCapabilities.modernSyncActive()) {
				// Coalesce StagedVertexBuffer$GpuBufferPool's 50-150x/frame zero-timeout fence polls
				// over a 50 us window (matching GlCommandEncoderMixin), so JNI overhead drops without
				// latching a stale "incomplete" result for the entire rest of the frame.
				long nowNs = System.nanoTime();
				if (gauntlet$zeroPollSubmitIndex != currentSubmitIndex
						|| nowNs - gauntlet$zeroPollNs >= GAUNTLET$ZERO_POLL_COALESCE_NS) {
					long completed = gauntlet$querySubmitCounter();
					if (completed >= 0L) {
						if (completed > completedSubmitIndex) {
							completedSubmitIndex = completed;
						}
						gauntlet$zeroPollSubmitIndex = currentSubmitIndex;
						gauntlet$zeroPollNs = nowNs;
						return completedSubmitIndex >= submitIndex;
					}
				} else {
					return completedSubmitIndex >= submitIndex;
				}
			}
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkSemaphoreWaitInfo waitInfo = VkSemaphoreWaitInfo.calloc(stack)
				.sType$Default()
				.pSemaphores(stack.longs(submitSemaphore))
				.pValues(stack.longs(submitIndex))
				.semaphoreCount(1);
			int res = VK12.vkWaitSemaphores(device.vkDevice(), waitInfo, timeoutNs);
			VulkanUtils.crashIfFailure(device, res, "Failed to wait for semaphore");
			boolean done = res == VK12.VK_SUCCESS;
			if (done) {
				if (timeoutNs != 0L) {
					int wSlot = (int) (submitIndex & 3L);
					gauntlet$awaitBlockSubmitId[wSlot] = submitIndex;
					gauntlet$awaitBlockReturnNs[wSlot] = System.nanoTime();
				}
				if (submitIndex > completedSubmitIndex) {
					completedSubmitIndex = submitIndex;
				}
			}
			if (VulkanDiagTracker.ENABLED) {
				VulkanDiagTracker.recordWaitSem(System.nanoTime() - waitStartNs);
			}
			return done;
		}
	}

	// --- Render pass end: lazily suspend compatible passes or release pooled bindings & defer barrier ---

	@WrapMethod(method = "submitRenderPass")
	private void gauntlet$closePass(Operation<Void> original) {
		if (gauntlet$trySuspendPass()) {
			return;
		}
		VulkanRenderPass closing = currentRenderPass;
		original.call();
		if (closing instanceof VulkanRenderPassBridge bridge) {
			if (gauntlet$pooledPass == null && RenderSystem.isOnRenderThread() && bridge.gauntlet$canPool()) {
				bridge.gauntlet$parkForPool();
				gauntlet$pooledPass = closing;
			} else {
				bridge.gauntlet$releaseBindings();
			}
		}
	}

	@Unique
	private boolean gauntlet$trySuspendPass() {
		if (currentRenderPass != null
			&& gauntlet$activeSingleColor
			&& currentCommandBuffer != null
			&& VulkanModernCapabilities.modernSyncActive()
			&& VulkanModernCapabilities.get().checkpointsBypassed()
			&& currentRenderPass instanceof VulkanRenderPassBridge bridge
			&& bridge.gauntlet$canSuspend()) {
			gauntlet$suspendedPass = currentRenderPass;
			gauntlet$suspendedColorView = gauntlet$activeColorView;
			gauntlet$suspendedDepthView = gauntlet$activeDepthView;
			gauntlet$suspendedRenderArea = gauntlet$activeRenderArea;
			currentRenderPass = null;
			return true;
		}
		return false;
	}

	@WrapOperation(
		method = "submitRenderPass",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vulkan/VulkanCommandEncoder;memoryBarrier(Lorg/lwjgl/system/MemoryStack;)V")
	)
	private void gauntlet$deferRenderPassBarrier(VulkanCommandEncoder self, MemoryStack stack, Operation<Void> original) {
		if (VulkanModernCapabilities.modernSyncActive()) {
			gauntlet$pendingGraphics = true;
		} else {
			original.call(self, stack);
		}
	}

	// --- Transfers: coalesce disjoint ranges into one barrier, flush only on an overlapping hazard ---

	/**
	 * Makes pending transfers visible first when this access overlaps one of them (RAW/WAW/WAR,
	 * unknown target, or a full table). For buffer transfers ({@code !isImage}), pending render-pass
	 * barriers are only flushed early when the written buffer range overlaps a buffer read recorded
	 * by a prior render pass (WAR) or an untracked graphics access; disjoint uniform ring slices
	 * (e.g., multi-pass blur rings) defer and coalesce into one combined barrier at the next pass.
	 * {@code readHandle == -1} means the transfer reads only fresh staging memory.
	 */
	@Unique
	private void gauntlet$syncBeforeTransfer(long readHandle, long readOffset, long writeHandle, long writeOffset,
		long length, boolean isImage) {
		TransferRangeTracker transfers = gauntlet$transfers;
		boolean reads = readHandle != -1L;
		boolean transferConflict = (reads && transfers.conflicts(readHandle, readOffset, length, false))
			|| transfers.conflicts(writeHandle, writeOffset, length, true);
		if (transferConflict) {
			gauntlet$flushBarriers();
		} else if (gauntlet$pendingGraphics && (isImage
				|| gauntlet$graphicsReads.conflicts(writeHandle, writeOffset, length, true)
				|| (reads && gauntlet$graphicsReads.conflicts(readHandle, readOffset, length, false)))) {
			gauntlet$flushGraphicsOnly();
		}
		if (reads) {
			transfers.recordRead(readHandle, readOffset, length);
		}
		transfers.recordWrite(writeHandle, writeOffset, length);
	}

	@Inject(method = "writeToBuffer", at = @At("HEAD"), cancellable = true)
	private void gauntlet$syncBeforeWriteBuffer(GpuBufferSlice slice, ByteBuffer data, CallbackInfo ci) {
		gauntlet$finishSuspendedPass();
		if (!VulkanModernCapabilities.modernSyncActive()) {
			return;
		}
		VulkanGpuBuffer dst = slice != null && slice.buffer() instanceof VulkanGpuBuffer vk ? vk : null;
		long dstHandle = dst != null ? dst.vkBuffer() : 0L;
		long dstOffset = slice != null ? slice.offset() : 0L;
		long length = data != null ? data.remaining() : slice != null ? slice.length() : TransferRangeTracker.WHOLE;
		if (dst != null && data != null && length == 0L && slice.length() >= 0L) {
			// VUID-VkBufferCopy-size-01988 forbids size == 0 in vkCmdCopyBuffer; a zero-byte write is a no-op.
			ci.cancel();
			return;
		}
		gauntlet$syncBeforeTransfer(-1L, 0L, dstHandle, dstOffset, length, false);
		if (dst != null && data != null && length > 0L) {
			long scratch = gauntlet$scratch();
			if (scratch != 0L) {
				long[] stagedAt = gauntlet$stagedAt;
				long srcHandle;
				long srcOffset;
				if ((Object) transientMemory instanceof VulkanTransientMemoryFastAccess fast
					&& fast.gauntlet$stageForCopy(data, 1L, stagedAt)) {
					srcHandle = stagedAt[0];
					srcOffset = stagedAt[1];
				} else {
					GpuBufferSlice staged = ((Object) transientMemory instanceof VulkanTransientMemoryFastAccess fast)
						? fast.gauntlet$uploadStagingSingle(data, 1L, 16)
						: transientMemory.uploadStaging(data, 1L, 16);
					srcHandle = ((VulkanGpuBuffer) staged.buffer()).vkBuffer();
					srcOffset = staged.offset();
				}
				long copy = scratch + GAUNTLET$COPY_OFFSET;
				MemoryUtil.memPutLong(copy + VkBufferCopy.SRCOFFSET, srcOffset);
				MemoryUtil.memPutLong(copy + VkBufferCopy.DSTOFFSET, dstOffset);
				MemoryUtil.memPutLong(copy + VkBufferCopy.SIZE, length);
				VK12.nvkCmdCopyBuffer(commandBuffer(), srcHandle, dstHandle, 1, copy);
				ci.cancel();
			}
		}
	}

	@WrapOperation(
		method = "writeToBuffer",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vulkan/VulkanCommandEncoder;memoryBarrier(Lorg/lwjgl/system/MemoryStack;)V")
	)
	private void gauntlet$deferWriteBufferBarrier(VulkanCommandEncoder self, MemoryStack stack, Operation<Void> original) {
		// The write's range was recorded at HEAD; the barrier is emitted on the next hazard or pass.
		if (!VulkanModernCapabilities.modernSyncActive()) {
			original.call(self, stack);
		}
	}

	@Inject(method = "writeToTexture", at = @At("HEAD"))
	private void gauntlet$syncBeforeWriteTexture(GpuTexture texture, ByteBuffer data, int mip, int depthOrLayer,
												 int x, int y, int width, int height, CallbackInfo ci) {
		gauntlet$finishSuspendedPass();
		if (VulkanModernCapabilities.modernSyncActive()) {
			// Whole image: sub-rectangle writes share one layout and are not split by range.
			long handle = texture instanceof VulkanGpuTexture vk ? vk.vkImage() : 0L;
			gauntlet$syncBeforeTransfer(-1L, 0L, handle, 0L, TransferRangeTracker.WHOLE, true);
			gauntlet$pendingImageTransfer = true;
		}
	}

	@WrapOperation(
		method = "writeToTexture",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vulkan/VulkanCommandEncoder;memoryBarrier(Lorg/lwjgl/system/MemoryStack;)V")
	)
	private void gauntlet$deferWriteTextureBarrier(VulkanCommandEncoder self, MemoryStack stack, Operation<Void> original) {
		if (!VulkanModernCapabilities.modernSyncActive()) {
			original.call(self, stack);
		}
	}

	/**
	 * Buffer-to-buffer copy: flushes only when the source overlaps a pending write (RAW) or the
	 * destination overlaps a pending access, so heap compaction / growth copies coalesce.
	 */
	@Inject(method = "copyToBuffer", at = @At("HEAD"), cancellable = true)
	private void gauntlet$syncBeforeCopyBuffer(GpuBufferSlice src, GpuBufferSlice dst, CallbackInfo ci) {
		gauntlet$finishSuspendedPass();
		if (!VulkanModernCapabilities.modernSyncActive()) {
			return;
		}
		VulkanGpuBuffer vkSrc = src != null && src.buffer() instanceof VulkanGpuBuffer vk ? vk : null;
		VulkanGpuBuffer vkDst = dst != null && dst.buffer() instanceof VulkanGpuBuffer vk ? vk : null;
		long srcHandle = vkSrc != null ? vkSrc.vkBuffer() : 0L;
		long dstHandle = vkDst != null ? vkDst.vkBuffer() : 0L;
		long srcOffset = src != null ? src.offset() : 0L;
		long dstOffset = dst != null ? dst.offset() : 0L;
		long length = src != null ? src.length() : TransferRangeTracker.WHOLE;
		if (vkSrc != null && vkDst != null && length == 0L) {
			ci.cancel();
			return;
		}
		gauntlet$syncBeforeTransfer(srcHandle, srcOffset, dstHandle, dstOffset, length, false);
		if (vkSrc != null && vkDst != null && length > 0L) {
			long scratch = gauntlet$scratch();
			if (scratch != 0L) {
				long copy = scratch + GAUNTLET$COPY_OFFSET;
				MemoryUtil.memPutLong(copy + VkBufferCopy.SRCOFFSET, srcOffset);
				MemoryUtil.memPutLong(copy + VkBufferCopy.DSTOFFSET, dstOffset);
				MemoryUtil.memPutLong(copy + VkBufferCopy.SIZE, length);
				VK12.nvkCmdCopyBuffer(commandBuffer(), srcHandle, dstHandle, 1, copy);
				ci.cancel();
			}
		}
	}

	@WrapOperation(
		method = "copyToBuffer",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vulkan/VulkanCommandEncoder;memoryBarrier(Lorg/lwjgl/system/MemoryStack;)V")
	)
	private void gauntlet$deferCopyBufferBarrier(VulkanCommandEncoder self, MemoryStack stack, Operation<Void> original) {
		// Both ranges were recorded at HEAD; the barrier is emitted on the next hazard or pass.
		if (!VulkanModernCapabilities.modernSyncActive()) {
			original.call(self, stack);
		}
	}

	// --- Texture copies & clears: flush pending writes first, then defer an untracked transfer barrier ---

	@Inject(method = {"copyBufferToTexture", "copyTextureToTexture",
		"clearColorTexture", "clearDepthTexture",
		"clearColorAndDepthTextures"},
		at = @At("HEAD"))
	private void gauntlet$syncBeforeDependentTransfer(CallbackInfo ci) {
		gauntlet$finishSuspendedPass();
		if (VulkanModernCapabilities.modernSyncActive()) {
			gauntlet$flushBarriers();
		}
	}

	/**
	 * Sub-rectangle {@code clearColorAndDepthTextures} opens a pass on temporary {@code GpuTextureView}s
	 * and closes those views before returning; finish any suspended pass immediately so closed views
	 * are never kept alive inside an open {@code vkCmdBeginRenderingKHR}.
	 */
	@Inject(method = "clearColorAndDepthTextures", at = @At("RETURN"))
	private void gauntlet$finishSuspendedAfterRectClear(CallbackInfo ci) {
		gauntlet$finishSuspendedPass();
	}

	@WrapOperation(
		method = {"copyBufferToTexture", "copyTextureToTexture",
			"clearColorTexture", "clearDepthTexture",
			"clearColorAndDepthTextures(Lcom/mojang/blaze3d/textures/GpuTexture;Lorg/joml/Vector4fc;Lcom/mojang/blaze3d/textures/GpuTexture;D)V"},
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vulkan/VulkanCommandEncoder;memoryBarrier(Lorg/lwjgl/system/MemoryStack;)V")
	)
	private void gauntlet$deferDependentTransferBarrier(VulkanCommandEncoder self, MemoryStack stack, Operation<Void> original) {
		if (VulkanModernCapabilities.modernSyncActive()) {
			gauntlet$markUntrackedTransfer();
		} else {
			original.call(self, stack);
		}
	}

	// --- GPU-to-CPU readback (screenshots / pixel reads): flush first, then narrow transfer->host barrier ---

	@Inject(
		method = "copyTextureToBuffer(Lcom/mojang/blaze3d/textures/GpuTexture;Lcom/mojang/blaze3d/buffers/GpuBuffer;JLjava/lang/Runnable;IIIII)V",
		at = @At("HEAD")
	)
	private void gauntlet$syncBeforeReadback(CallbackInfo ci) {
		gauntlet$finishSuspendedPass();
		if (VulkanModernCapabilities.modernSyncActive()) {
			gauntlet$flushBarriers();
		}
	}

	@WrapOperation(
		method = "copyTextureToBuffer(Lcom/mojang/blaze3d/textures/GpuTexture;Lcom/mojang/blaze3d/buffers/GpuBuffer;JLjava/lang/Runnable;IIIII)V",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vulkan/VulkanCommandEncoder;memoryBarrier(Lorg/lwjgl/system/MemoryStack;)V")
	)
	private void gauntlet$narrowReadbackBarrier(VulkanCommandEncoder self, MemoryStack stack, Operation<Void> original) {
		if (VulkanModernCapabilities.modernSyncActive()) {
			gauntlet$emitBarrier(commandBuffer(), GAUNTLET$STAGE_TRANSFER, GAUNTLET$ACCESS_TRANSFER_WRITE,
				KHRSynchronization2.VK_PIPELINE_STAGE_2_HOST_BIT_KHR | GAUNTLET$STAGE_TRANSFER | GAUNTLET$STAGE_ALL_GRAPHICS,
				KHRSynchronization2.VK_ACCESS_2_HOST_READ_BIT_KHR | GAUNTLET$ACCESS_ALL_CONSUMERS);
		} else {
			original.call(self, stack);
		}
	}
}
