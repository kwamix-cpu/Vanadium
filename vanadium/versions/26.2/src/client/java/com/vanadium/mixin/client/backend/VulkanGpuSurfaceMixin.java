package com.vanadium.mixin.client.backend;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.config.VanadiumConfig;
import com.vanadium.core.render.AcquireSemaphorePool;
import com.vanadium.core.render.SubmitDepth;
import com.vanadium.core.render.SwapchainAcquireQueue;
import com.vanadium.core.pacing.CapturePacingPolicy;
import com.vanadium.core.pacing.LatestReadyOverlap;
import com.vanadium.platform.BorderlessFlipWindow;
import com.vanadium.platform.Win32DisplayRuntime;
import com.vanadium.render.backend.VulkanAsyncPresenter;
import com.vanadium.render.backend.VulkanDxgiAsyncPresenter;
import com.vanadium.render.backend.VulkanEncoderBridge;
import com.vanadium.render.backend.VulkanLowLatencyRuntime;
import com.vanadium.render.pacing.CaptureOptimizationService;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.vanadium.render.backend.VulkanDiagTracker;
import com.vanadium.render.backend.VulkanMailboxMonitor;
import com.vanadium.render.backend.VulkanModernCapabilities;
import com.vanadium.render.backend.VulkanNativeLowLatency;
import com.vanadium.render.backend.VulkanQueueWait;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.GpuSurface;
import com.mojang.blaze3d.systems.SurfaceException;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import com.mojang.blaze3d.vulkan.VulkanGpuSurface;
import com.mojang.blaze3d.vulkan.VulkanGpuTexture;
import com.mojang.blaze3d.vulkan.VulkanQueue;
import com.mojang.blaze3d.vulkan.VulkanUtils;
import com.mojang.blaze3d.vulkan.checkpoints.CheckpointExtension;
import it.unimi.dsi.fastutil.longs.LongList;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;
import net.minecraft.client.Minecraft;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.EXTFullScreenExclusive;
import org.lwjgl.vulkan.KHRPresentModeFifoLatestReady;
import org.lwjgl.vulkan.KHRSurface;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkMemoryBarrier2;
import org.lwjgl.vulkan.VkPresentIdKHR;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSemaphoreSubmitInfo;
import org.lwjgl.vulkan.VkSubmitInfo2;
import org.lwjgl.vulkan.VkSurfaceCapabilitiesKHR;
import org.lwjgl.vulkan.VkSurfaceFullScreenExclusiveInfoEXT;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;
import org.lwjgl.vulkan.VkSwapchainLatencyCreateInfoNV;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Modernizes Vulkan swapchain presentation and blit synchronization:
 * <ul>
 *   <li>Overlaps blocking Windows/WDDM {@code vkQueuePresentKHR} + next-frame
 *       {@code vkAcquireNextImageKHR} (~290 us/frame on RX 9070 XT) with next-frame CPU rendering
 *       on a dedicated {@link VulkanAsyncPresenter} worker thread when VSync is off
 *       ({@code IMMEDIATE} / {@code MAILBOX}), while preserving strict Vulkan external
 *       synchronization.</li>
 *   <li>Waits on {@code acquireSemaphore} at {@code VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR}
 *       instead of {@code ALL_COMMANDS}.</li>
 *   <li>Transitions swapchain image to {@code PRESENT_SRC_KHR} with {@code dstStageMask = NONE}
 *       and replaces the trailing global cache-flushing barrier with a pure execution dependency
 *       ({@code TRANSFER -> COLOR_ATTACHMENT_OUTPUT | TRANSFER}, access masks 0).</li>
 * </ul>
 */
@Mixin(VulkanGpuSurface.class)
abstract class VulkanGpuSurfaceMixin {
	@Shadow @Final private VulkanDevice device;
	@Shadow @Final private VkQueue presentQueue;
	@Shadow private long swapchain;
	@Shadow private int swapchainWidth;
	@Shadow private int swapchainHeight;
	@Shadow @Final private LongList swapchainImages;
	@Shadow @Final private long[] acquireSemaphores;
	@Shadow private int currentAcquireSemaphore;
	@Shadow private long[] presentSemaphores;
	@Shadow private int currentImageIndex;
	@Shadow private SurfaceException eatenException;
	@Shadow private boolean swapchainSuboptimal;
	@Shadow private boolean swapchainOutOfDate;
	@Shadow @Final private long surface;
	@Shadow @Final private Set<GpuSurface.PresentMode> supportedPresentModes;
	@Shadow public abstract void acquireNextTexture() throws SurfaceException;

	@Unique private static final long VANADIUM$ACQUIRE_BLOCK_THRESHOLD_NS = 150_000L;
	@Unique private static final long VANADIUM$SUBOPTIMAL_COOLDOWN_NS = 2_000_000_000L;
	@Unique private static final boolean VANADIUM$BLIT_WAIT_STAGE =
		!"false".equals(System.getProperty("vanadium.vulkan.blitWaitStage"));
	@Unique private static final int VANADIUM$DEEP_ACQUIRE_DEPTH =
		Math.max(2, Math.min(3, Integer.getInteger("vanadium.vulkan.deepAcquireDepth", 3)));

	@Unique private long vanadium$t0;
	@Unique private long vanadium$acquireStartNs;
	@Unique private long vanadium$presentStartNs;
	@Unique private boolean vanadium$uncappedMode;
	@Unique private final LatestReadyOverlap vanadium$overlap = new LatestReadyOverlap();
	@Unique private VulkanMailboxMonitor vanadium$mailboxMonitor;
	/** Which acquire semaphores are free; sized lazily to {@code acquireSemaphores}. */
	@Unique private AcquireSemaphorePool vanadium$semaphores;
	/** Acquired images no blit will consume: their semaphores are waited on at the next drain. */
	@Unique private VulkanQueueWait.AcquireDrainBuffer vanadium$acquireDrain;
	@Unique private final IntConsumer vanadium$drainSink = this::vanadium$queueDrain;
	/** Encoder of the latest blit, for submit indices. */
	@Unique private VulkanEncoderBridge vanadium$encoder;
	/** Second present-capable queue chosen while creating the swapchain, or null. */
	@Unique private VkQueue vanadium$plannedDualQueue;
	@Unique private IntBuffer vanadium$sharedFamilies;
	@Unique private boolean vanadium$deferredAcquire;
	@Unique private boolean vanadium$skipPresent;
	@Unique private int vanadium$lastSurfaceMinImages;
	@Unique private int vanadium$lastSurfaceMaxImages;
	@Unique private int vanadium$lastVanillaRequestedImages;
	@Unique private int vanadium$lastRequestedImageCount;
	@Unique private boolean vanadium$requestedUncapped;
	@Unique private boolean vanadium$lastCaptureActive;
	@Unique private long vanadium$lastSuboptimalReconfigNs;
	@Unique private boolean vanadium$surfaceSupportsFifoLatestReady;
	@Unique private boolean vanadium$effectiveFifoLatestReady;
	// Persistent off-heap scratch block for zero-alloc in-place swapchain blit (no transient CB or MemoryStack).
	@Unique private long vanadium$blitScratch;
	@Unique private long vanadium$blitDepInAddr;
	@Unique private long vanadium$blitRegionAddr;
	@Unique private long vanadium$blitDepOutAddr;
	@Unique private VkImageMemoryBarrier2 vanadium$blitBarrierIn;
	@Unique private VkImageMemoryBarrier2 vanadium$blitBarrierOut;
	@Unique private VkImageBlit vanadium$blitRegion;
	@Unique private int vanadium$lastBlitW = -1;
	@Unique private int vanadium$lastBlitH = -1;
	@Unique private int vanadium$lastBlitMip = -1;
	@Unique private boolean vanadium$blitDiagRecorded;
	// Windows Vulkan -> DXGI Flip-Model async presentation state + off-heap external-release scratch.
	@Unique private boolean vanadium$dxgiActiveThisFrame;
	// Prepare/commit can retire the core before we consume earlier WSI acquires.
	@Unique private boolean vanadium$dxgiHandoffPending;
	@Unique private boolean vanadium$dxgiBlitRecorded;
	@Unique private boolean vanadium$forceNativeAcquire;
	@Unique private int vanadium$dxgiMismatchStreak;
	@Unique private int vanadium$dxgiSlot = -1;
	@Unique private long vanadium$dxgiTimelineSem;
	@Unique private long vanadium$dxgiSubmitIndex;
	@Unique private long vanadium$dxBlitScratch;
	@Unique private long vanadium$dxBlitDepInAddr;
	@Unique private long vanadium$dxBlitDepOutAddr;
	@Unique private VkImageMemoryBarrier2 vanadium$dxBlitBarrierIn;
	@Unique private VkImageMemoryBarrier2 vanadium$dxBlitBarrierOut;
	@Unique private int vanadium$dxBlitQueueFamily = -1;

	/**
	 * Vanilla's {@code convertPresentModes} ignores non-core present modes such as
	 * {@code VK_PRESENT_MODE_FIFO_LATEST_READY_KHR} (1000361000). Detect it directly from the raw
	 * Vulkan surface mode list so modern AMD/NVIDIA drivers can use tear-free latest-ready scanout.
	 */
	@Inject(method = "convertPresentModes", at = @At("HEAD"))
	private void vanadium$detectFifoLatestReadyMode(IntBuffer modes, CallbackInfoReturnable<Set<GpuSurface.PresentMode>> cir) {
		boolean found = false;
		if (modes != null) {
			for (int i = modes.position(); i < modes.limit(); i++) {
				if (modes.get(i) == KHRPresentModeFifoLatestReady.VK_PRESENT_MODE_FIFO_LATEST_READY_KHR) {
					found = true;
					break;
				}
			}
		}
		vanadium$surfaceSupportsFifoLatestReady = found;
	}

	// Three submitted frames, two images acquired ahead and one being acquired. AcquireSemaphorePool
	// only hands out semaphores whose last wait has completed. Kept across resize.
	@ModifyConstant(method = "<init>", constant = @Constant(intValue = 2, ordinal = 0))
	private int vanadium$expandAcquireSemaphoreRing(int vanillaCount) {
		return 8;
	}

	@Unique
	private AcquireSemaphorePool vanadium$semaphores() {
		AcquireSemaphorePool pool = vanadium$semaphores;
		if (pool == null || pool.size() != acquireSemaphores.length) {
			pool = new AcquireSemaphorePool(acquireSemaphores.length);
			vanadium$semaphores = pool;
		}
		return pool;
	}

	@Unique
	private long vanadium$completedSubmit(boolean poll) {
		VulkanEncoderBridge encoder = vanadium$encoder;
		if (encoder == null) {
			return Long.MIN_VALUE;
		}
		return poll ? encoder.vanadium$pollCompletedSubmitIndex() : encoder.vanadium$completedSubmitIndex();
	}

	@Unique
	private VulkanQueueWait.AcquireDrainBuffer vanadium$acquireDrainBuffer() {
		VulkanQueueWait.AcquireDrainBuffer buf = vanadium$acquireDrain;
		if (buf == null) {
			buf = new VulkanQueueWait.AcquireDrainBuffer();
			vanadium$acquireDrain = buf;
		}
		return buf;
	}

	@Unique
	private void vanadium$queueDrain(int semaphoreIndex) {
		vanadium$acquireDrainBuffer().record(semaphoreIndex);
	}

	/** Pre-acquiring extra images needs matching spare images beyond the surface minimum. */
	@Unique
	private int vanadium$deepAcquireDepth() {
		if (!vanadium$deepAcquire()) {
			return 1;
		}
		if (VANADIUM$DEEP_ACQUIRE_DEPTH >= 3
			&& !vanadium$effectiveFifoLatestReady
			&& vanadium$lastSurfaceMinImages > 0
			&& Math.min(vanadium$lastRequestedImageCount, swapchainImages.size()) - vanadium$lastSurfaceMinImages >= 3) {
			return 3;
		}
		return 2;
	}

	/** Pre-acquiring a second image needs one more than the surface's minimum spare images. */
	@Unique
	private boolean vanadium$deepAcquire() {
		VanadiumConfig cfg = VanadiumCommon.config();
		return SubmitDepth.ALLOWED && cfg.backendVulkanThroughputQueue
			&& cfg.backendVulkanLowLatency != VanadiumConfig.VulkanLowLatencyMode.ULTRA
			&& VanadiumPacerRuntime.isUncappedThroughputFrame()
			&& SubmitDepth.supportsDeepAcquire(vanadium$effectiveFifoLatestReady, vanadium$lastSurfaceMinImages,
				Math.min(vanadium$lastRequestedImageCount, swapchainImages.size()));
	}

	/**
	 * Drains both presenter lanes and every pre-acquired image no blit will consume, then points
	 * vanilla's acquire cursor at a semaphore nothing waits on. Uses {@link VulkanQueueWait} for
	 * bounded, result-checked fence waits with independent deferred fence ownership. Returns the
	 * number of drained stale acquires ({@code >= 0}), or {@code -1} if a bounded queue wait fails
	 * or times out (leaving the semaphore pool conservatively un-idled until completion is proven).
	 */
	@Unique
	private int vanadium$drainAcquire(long timeoutNs) {
		VulkanAsyncPresenter.setDeepPipeline(false);
		AcquireSemaphorePool pool = vanadium$semaphores();
		VulkanQueueWait.AcquireDrainBuffer drainBuf = vanadium$acquireDrainBuffer();
		VulkanAsyncPresenter.drainAcquires(vanadium$drainSink, sem -> pool.acquired(sem, false));
		int count = drainBuf.drain(device.vkDevice(), device.graphicsQueue().vkQueue(), acquireSemaphores, timeoutNs, pool);
		if (count < 0) {
			vanadium$deferredAcquire = false;
			return -1;
		}
		int free = pool.nextFree(vanadium$completedSubmit(false));
		if (free < 0) {
			free = pool.nextFree(vanadium$completedSubmit(true));
		}
		if (free < 0) {
			if (VulkanAsyncPresenter.isWorkerTimedOut() || VulkanAsyncPresenter.isGpuDrainTimedOut() || !drainBuf.canIdlePool()) {
				vanadium$deferredAcquire = false;
				return -1;
			}
			VulkanQueueWait.Result res = VulkanQueueWait.waitQueueBounded(
				device.vkDevice(), device.graphicsQueue().vkQueue(), null,
				timeoutNs, "Vulkan acquire semaphore pool idle");
			if (res != VulkanQueueWait.Result.OK || !drainBuf.canIdlePool()) {
				vanadium$deferredAcquire = false;
				return -1;
			}
			pool.idle();
			free = 0;
		}
		currentAcquireSemaphore = pool.vanillaCursorFor(free);
		vanadium$deferredAcquire = false;
		return count;
	}

	@WrapMethod(method = "destroySwapchain")
	private void vanadium$wrapDestroySwapchain(Operation<Void> original) {
		boolean ownsBudget = VulkanQueueWait.beginTeardownBudget(VulkanQueueWait.TEARDOWN_WAIT_NS);
		try {
			vanadium$drainAsyncBeforeDestroy();
			original.call();
			vanadium$afterDestroySwapchain();
		} finally {
			VulkanQueueWait.endTeardownBudget(ownsBudget);
		}
	}

	@WrapMethod(method = "close")
	private void vanadium$wrapClose(Operation<Void> original) {
		boolean ownsBudget = VulkanQueueWait.beginTeardownBudget(VulkanQueueWait.TEARDOWN_WAIT_NS);
		try {
			vanadium$drainAsyncBeforeDestroy();
			original.call();
			vanadium$releaseNativeLowLatency();
		} finally {
			VulkanQueueWait.endTeardownBudget(ownsBudget);
		}
	}

	@Unique
	private void vanadium$drainAsyncBeforeDestroy() {
		vanadium$mailboxMonitor = null;
		vanadium$dxgiActiveThisFrame = false;
		vanadium$dxgiBlitRecorded = false;
		vanadium$dxgiSlot = -1;
		Throwable failure = null;
		try {
			VulkanDxgiAsyncPresenter.hideAndDrain();
		} catch (Throwable t) {
			failure = t;
		}
		try {
			if (vanadium$drainAcquire(VulkanQueueWait.TEARDOWN_WAIT_NS) < 0) {
				throw new IllegalStateException("Timed out draining Vulkan acquire semaphores before swapchain teardown");
			}
		} catch (Throwable t) {
			if (failure == null) failure = t;
			else failure.addSuppressed(t);
		}
		try {
			VulkanAsyncPresenter.setDualQueue(null);
		} catch (Throwable t) {
			if (failure == null) failure = t;
			else failure.addSuppressed(t);
		} finally {
			vanadium$dxgiMismatchStreak = 0;
			vanadium$skipPresent = false;
			vanadium$lastRequestedImageCount = 0;
			vanadium$overlap.reset();
			vanadium$uncappedMode = false;
			vanadium$effectiveFifoLatestReady = false;
			VulkanModernCapabilities.setPresentMode(VulkanModernCapabilities.PresentMode.UNKNOWN);
			VulkanAsyncPresenter.setSurfaceActive(false, false);
			VulkanNativeLowLatency.onSwapchainDestroyed();
		}
		if (failure != null) {
			if (failure instanceof RuntimeException re) throw re;
			if (failure instanceof Error e) throw e;
			throw new IllegalStateException("Failed to drain async Vulkan surface state before destroy", failure);
		}
	}

	@Unique
	private void vanadium$afterDestroySwapchain() {
		VulkanQueueWait.reapPendingFences();
		if (vanadium$acquireDrainBuffer().canIdlePool()) {
			vanadium$semaphores().idle();
		}
	}

	@Unique
	private void vanadium$releaseNativeLowLatency() {
		VulkanDxgiAsyncPresenter.destroy();
		VulkanNativeLowLatency.onSurfaceClosed();
		long dxScratch = vanadium$dxBlitScratch;
		if (dxScratch != 0L) {
			vanadium$dxBlitScratch = 0L;
			vanadium$dxBlitDepInAddr = 0L;
			vanadium$dxBlitDepOutAddr = 0L;
			vanadium$dxBlitBarrierIn = null;
			vanadium$dxBlitBarrierOut = null;
			vanadium$dxBlitQueueFamily = -1;
			MemoryUtil.nmemFree(dxScratch);
		}
		long scratch = vanadium$blitScratch;
		if (scratch != 0L) {
			vanadium$blitScratch = 0L;
			vanadium$blitDepInAddr = 0L;
			vanadium$blitRegionAddr = 0L;
			vanadium$blitDepOutAddr = 0L;
			vanadium$blitBarrierIn = null;
			vanadium$blitBarrierOut = null;
			vanadium$blitRegion = null;
			vanadium$lastBlitW = -1;
			vanadium$lastBlitH = -1;
			vanadium$lastBlitMip = -1;
			MemoryUtil.nmemFree(scratch);
		}
		IntBuffer families = vanadium$sharedFamilies;
		if (families != null) {
			vanadium$sharedFamilies = null;
			MemoryUtil.memFree(families);
		}
		vanadium$encoder = null;
	}

	@Unique
	private boolean vanadium$ensureBlitScratch() {
		if (vanadium$blitScratch != 0L) {
			return true;
		}
		int offBarrierIn = 0;
		int offDepIn = (offBarrierIn + VkImageMemoryBarrier2.SIZEOF + 7) & ~7;
		int offBlit = (offDepIn + VkDependencyInfo.SIZEOF + 7) & ~7;
		int offBarrierOut = (offBlit + VkImageBlit.SIZEOF + 7) & ~7;
		int offMemBarrierOut = (offBarrierOut + VkImageMemoryBarrier2.SIZEOF + 7) & ~7;
		int offDepOut = (offMemBarrierOut + VkMemoryBarrier2.SIZEOF + 7) & ~7;
		int totalSize = (offDepOut + VkDependencyInfo.SIZEOF + 15) & ~15;

		long mem = MemoryUtil.nmemCalloc(1L, totalSize);
		if (mem == 0L) {
			return false;
		}
		long blitStage = VANADIUM$BLIT_WAIT_STAGE
			? KHRSynchronization2.VK_PIPELINE_STAGE_2_BLIT_BIT_KHR
			: KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR;
		VkImageMemoryBarrier2 bIn = VkImageMemoryBarrier2.create(mem + offBarrierIn)
			.sType$Default()
			.srcStageMask(blitStage)
			.srcAccessMask(0L)
			.dstStageMask(blitStage)
			.dstAccessMask(KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR)
			.oldLayout(VK10.VK_IMAGE_LAYOUT_UNDEFINED)
			.newLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
			.srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
			.dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED);
		bIn.subresourceRange()
			.aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
			.baseMipLevel(0)
			.levelCount(1)
			.baseArrayLayer(0)
			.layerCount(1);

		long depInAddr = mem + offDepIn;
		VkDependencyInfo.create(depInAddr)
			.sType$Default()
			.pImageMemoryBarriers(VkImageMemoryBarrier2.create(mem + offBarrierIn, 1));

		long regionAddr = mem + offBlit;
		VkImageBlit region = VkImageBlit.create(regionAddr);
		region.srcSubresource()
			.aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
			.mipLevel(0)
			.baseArrayLayer(0)
			.layerCount(1);
		region.dstSubresource()
			.aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
			.mipLevel(0)
			.baseArrayLayer(0)
			.layerCount(1);
		region.srcOffsets(0).set(0, 0, 0);
		region.srcOffsets(1).set(0, 0, 1);
		region.dstOffsets(0).set(0, 0, 0);
		region.dstOffsets(1).set(0, 0, 1);

		VkImageMemoryBarrier2 bOut = VkImageMemoryBarrier2.create(mem + offBarrierOut)
			.sType$Default()
			.srcStageMask(blitStage)
			.srcAccessMask(KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR)
			// Chain the PRESENT_SRC layout transition into the subsequent present-semaphore signal.
			.dstStageMask(blitStage)
			.dstAccessMask(0L)
			.oldLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
			.newLayout(KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR)
			.srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
			.dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED);
		bOut.subresourceRange()
			.aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
			.baseMipLevel(0)
			.levelCount(1)
			.baseArrayLayer(0)
			.layerCount(1);

		VkMemoryBarrier2.create(mem + offMemBarrierOut)
			.sType$Default()
			.srcStageMask(blitStage)
			.srcAccessMask(0L)
			.dstStageMask(KHRSynchronization2.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT_KHR
				| KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR)
			.dstAccessMask(0L);

		long depOutAddr = mem + offDepOut;
		VkDependencyInfo.create(depOutAddr)
			.sType$Default()
			.pImageMemoryBarriers(VkImageMemoryBarrier2.create(mem + offBarrierOut, 1))
			.pMemoryBarriers(VkMemoryBarrier2.create(mem + offMemBarrierOut, 1));

		vanadium$blitScratch = mem;
		vanadium$blitDepInAddr = depInAddr;
		vanadium$blitRegionAddr = regionAddr;
		vanadium$blitDepOutAddr = depOutAddr;
		vanadium$blitBarrierIn = bIn;
		vanadium$blitBarrierOut = bOut;
		vanadium$blitRegion = region;
		vanadium$lastBlitW = -1;
		vanadium$lastBlitH = -1;
		vanadium$lastBlitMip = -1;
		return true;
	}

	@Unique
	private boolean vanadium$ensureDxBlitScratch(int graphicsQueueFamily) {
		if (vanadium$dxBlitScratch != 0L && vanadium$dxBlitQueueFamily == graphicsQueueFamily) {
			return true;
		}
		if (vanadium$dxBlitScratch != 0L) {
			MemoryUtil.nmemFree(vanadium$dxBlitScratch);
			vanadium$dxBlitScratch = 0L;
		}
		int offBarrierIn = 0;
		int offDepIn = (offBarrierIn + VkImageMemoryBarrier2.SIZEOF + 7) & ~7;
		int offBarrierOut = (offDepIn + VkDependencyInfo.SIZEOF + 7) & ~7;
		int offMemBarrierOut = (offBarrierOut + VkImageMemoryBarrier2.SIZEOF + 7) & ~7;
		int offDepOut = (offMemBarrierOut + VkMemoryBarrier2.SIZEOF + 7) & ~7;
		int totalSize = (offDepOut + VkDependencyInfo.SIZEOF + 15) & ~15;

		long mem = MemoryUtil.nmemCalloc(1L, totalSize);
		if (mem == 0L) {
			return false;
		}
		long blitStage = KHRSynchronization2.VK_PIPELINE_STAGE_2_BLIT_BIT_KHR;
		// Discard previous contents (UNDEFINED -> TRANSFER_DST_OPTIMAL): no EXTERNAL -> graphics acquire needed.
		VkImageMemoryBarrier2 bIn = VkImageMemoryBarrier2.create(mem + offBarrierIn)
			.sType$Default()
			.srcStageMask(KHRSynchronization2.VK_PIPELINE_STAGE_2_NONE_KHR)
			.srcAccessMask(0L)
			.dstStageMask(blitStage)
			.dstAccessMask(KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR)
			.oldLayout(VK10.VK_IMAGE_LAYOUT_UNDEFINED)
			.newLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
			.srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
			.dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED);
		bIn.subresourceRange()
			.aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
			.baseMipLevel(0)
			.levelCount(1)
			.baseArrayLayer(0)
			.layerCount(1);

		long depInAddr = mem + offDepIn;
		VkDependencyInfo.create(depInAddr)
			.sType$Default()
			.pImageMemoryBarriers(VkImageMemoryBarrier2.create(mem + offBarrierIn, 1));

		// Release shared image to VK_QUEUE_FAMILY_EXTERNAL in GENERAL layout; ordered before encoder's ALL_COMMANDS timeline signal.
		VkImageMemoryBarrier2 bOut = VkImageMemoryBarrier2.create(mem + offBarrierOut)
			.sType$Default()
			.srcStageMask(blitStage)
			.srcAccessMask(KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR)
			.dstStageMask(KHRSynchronization2.VK_PIPELINE_STAGE_2_NONE_KHR)
			.dstAccessMask(0L)
			.oldLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
			.newLayout(VK10.VK_IMAGE_LAYOUT_GENERAL)
			.srcQueueFamilyIndex(graphicsQueueFamily)
			.dstQueueFamilyIndex(VK11.VK_QUEUE_FAMILY_EXTERNAL);
		bOut.subresourceRange()
			.aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
			.baseMipLevel(0)
			.levelCount(1)
			.baseArrayLayer(0)
			.layerCount(1);

		VkMemoryBarrier2.create(mem + offMemBarrierOut)
			.sType$Default()
			.srcStageMask(blitStage)
			.srcAccessMask(0L)
			.dstStageMask(KHRSynchronization2.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT_KHR
				| KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR)
			.dstAccessMask(0L);

		long depOutAddr = mem + offDepOut;
		VkDependencyInfo.create(depOutAddr)
			.sType$Default()
			.pImageMemoryBarriers(VkImageMemoryBarrier2.create(mem + offBarrierOut, 1))
			.pMemoryBarriers(VkMemoryBarrier2.create(mem + offMemBarrierOut, 1));

		vanadium$dxBlitScratch = mem;
		vanadium$dxBlitDepInAddr = depInAddr;
		vanadium$dxBlitDepOutAddr = depOutAddr;
		vanadium$dxBlitBarrierIn = bIn;
		vanadium$dxBlitBarrierOut = bOut;
		vanadium$dxBlitQueueFamily = graphicsQueueFamily;
		return true;
	}

	@Unique
	private boolean vanadium$canUseDxgiPresent() {
		boolean nativeRequired = vanadium$forceNativeAcquire
			|| !VulkanDxgiAsyncPresenter.isEnabled()
			|| !vanadium$uncappedMode
			|| vanadium$effectiveFifoLatestReady
			|| eatenException != null
			|| swapchainOutOfDate
			|| swapchainSuboptimal
			|| swapchain == 0L
			|| vanadium$isExclusiveFullscreen()
			|| CaptureOptimizationService.isCaptureActive()
			|| (VulkanNativeLowLatency.blocksDxgi()
				&& VanadiumCommon.config().backendVulkanLowLatency != VanadiumConfig.VulkanLowLatencyMode.OFF)
			|| VanadiumCommon.config().backendVulkanLowLatency == VanadiumConfig.VulkanLowLatencyMode.ULTRA;
		if (nativeRequired) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		if (VulkanDxgiAsyncPresenter.ownsCurrentFrame()) {
			return VanadiumPacerRuntime.isUncappedThroughputFrame()
				|| VanadiumPacerRuntime.canStayOnDxgiForTransientFrame(mc);
		}
		return VanadiumPacerRuntime.canEnterDxgiFresh(mc);
	}

	/**
	 * Safely relinquishes DXGI window ownership BEFORE any native Vulkan WSI acquire or present:
	 * hides the DXGI child HWND first, drains outstanding DXGI work, and drops any stale
	 * pre-acquired WSI images while scheduling clean swapchain recreation so images are neither
	 * reused stale nor stranded.
	 */
	@Unique
	private void vanadium$handoffDxgiToNativeBeforeWsi(String reason) {
		if (!vanadium$dxgiHandoffPending && !VulkanDxgiAsyncPresenter.needsDrainForNative()) {
			VulkanDxgiAsyncPresenter.checkDevice(device.vkDevice());
			VulkanDxgiAsyncPresenter.noteNativeFrame();
			return;
		}
		long t0 = System.nanoTime();
		VulkanDxgiAsyncPresenter.hideAndDrain();
		VulkanDxgiAsyncPresenter.checkDevice(device.vkDevice());
		vanadium$dxgiHandoffPending = false;
		long drainNs = System.nanoTime() - t0;
		int drainedStale = 0;
		if (VulkanAsyncPresenter.hasPendingAcquire()
			&& !VulkanAsyncPresenter.isWorkerTimedOut()) {
			drainedStale = vanadium$drainAcquire(VulkanQueueWait.LIVE_DRAIN_WAIT_NS);
			VulkanDxgiAsyncPresenter.checkDevice(device.vkDevice());
			if (drainedStale < 0) {
				swapchainSuboptimal = true;
				swapchainOutOfDate = true;
				VulkanAsyncPresenter.setSurfaceActive(false, false);
				if (eatenException == null) {
					eatenException = new SurfaceException("Timed out draining stale Vulkan acquire semaphores during DXGI handoff");
				}
			} else if (drainedStale > 0) {
				swapchainSuboptimal = true;
				Minecraft mc = Minecraft.getInstance();
				if (mc != null) {
					mc.invalidateSurfaceConfiguration();
				}
				if (VulkanAsyncPresenter.shouldInvalidateSwapchainAfterDrain(
					drainedStale, swapchainImages.size(), vanadium$lastSurfaceMinImages)) {
					swapchainOutOfDate = true;
					VulkanAsyncPresenter.setSurfaceActive(false, false);
					if (eatenException == null) {
						eatenException = new SurfaceException("Vulkan swapchain invalidated after DXGI handoff");
					}
				}
			}
		}
		if (drainNs >= 50_000_000L) {
			VulkanModernCapabilities.LOGGER.warn("Slow Vulkan DXGI->WSI handoff ({}): drain={} ms, drainedStaleAcquires={}",
				reason, String.format(java.util.Locale.ROOT, "%.1f", drainNs / 1e6), drainedStale);
		} else if (VulkanDiagTracker.ENABLED) {
			VulkanModernCapabilities.LOGGER.info("Vulkan DXGI->WSI handoff ({}): drain={} us, drainedStaleAcquires={}",
				reason, drainNs / 1000L, drainedStale);
		}
	}

	@Unique
	private String vanadium$dxgiHandoffReason() {
		if (vanadium$forceNativeAcquire) return "blitFallback";
		if (!VulkanDxgiAsyncPresenter.isEnabled()) return "dxgiDisabled";
		if (!vanadium$uncappedMode) return "vsync";
		if (vanadium$effectiveFifoLatestReady) return "fifoLatestReady";
		if (eatenException != null || swapchainOutOfDate || swapchainSuboptimal || swapchain == 0L) return "swapchainReconfig";
		if (vanadium$isExclusiveFullscreen()) return "exclusiveFullscreen";
		if (CaptureOptimizationService.isCaptureActive()) return "capture";
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && com.vanadium.platform.RenderPlatform.isWindowMinimized(mc)) return "minimized";
		if (VulkanNativeLowLatency.blocksDxgi()
			&& VanadiumCommon.config().backendVulkanLowLatency != VanadiumConfig.VulkanLowLatencyMode.OFF) return "nvReflex";
		if (VanadiumCommon.config().backendVulkanLowLatency == VanadiumConfig.VulkanLowLatencyMode.ULTRA) return "ultra";
		if (VanadiumPacerRuntime.isUserGameplayFpsCapActive(mc)) return "userCap";
		if (!VulkanDxgiAsyncPresenter.ownsCurrentFrame()) return "notEnteredFresh";
		return "nonTransientCapped";
	}

	/**
	 * Uncapped present modes in borderless fullscreen or under a capture hook: the compositor or
	 * capture layer also holds the just-presented image, so a fourth image keeps
	 * {@code vkAcquireNextImageKHR} from stalling. FIFO keeps vanilla's count (no added latency).
	 */
	@WrapOperation(method = "configure", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;minImageCount(I)Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;"))
	private VkSwapchainCreateInfoKHR vanadium$swapchainHeadroom(VkSwapchainCreateInfoKHR info, int count,
			Operation<VkSwapchainCreateInfoKHR> original, @Local(argsOnly = true) GpuSurface.Configuration config,
			@Local VkSurfaceCapabilitiesKHR caps) {
		GpuSurface.PresentMode mode = config.presentMode();
		boolean uncapped = mode == GpuSurface.PresentMode.IMMEDIATE || mode == GpuSurface.PresentMode.MAILBOX;
		boolean captureActive = CaptureOptimizationService.isCaptureActive();
		int desired = CapturePacingPolicy.preferredVulkanSwapchainImages(caps.minImageCount(),
			caps.maxImageCount(), count, uncapped, Win32DisplayRuntime.isBorderlessActive(), captureActive);
		Integer imgOverride = Integer.getInteger("vanadium.vulkan.swapchainImages");
		if (uncapped && imgOverride != null && imgOverride > 0) {
			int minImg = Math.max(1, caps.minImageCount());
			int maxImg = caps.maxImageCount();
			desired = Math.max(minImg, imgOverride);
			if (maxImg > 0) {
				desired = Math.min(desired, maxImg);
			}
		}
		vanadium$lastSurfaceMinImages = caps.minImageCount();
		vanadium$lastSurfaceMaxImages = caps.maxImageCount();
		vanadium$lastVanillaRequestedImages = count;
		vanadium$requestedUncapped = uncapped;
		vanadium$lastRequestedImageCount = desired;
		vanadium$lastCaptureActive = captureActive;
		return original.call(info, desired);
	}

	/**
	 * Chains {@code VK_FULL_SCREEN_EXCLUSIVE_DISALLOWED_EXT} when creating a non-exclusive swapchain
	 * on Windows so exact-monitor-size borderless windows qualify for Windows DWM Hardware
	 * Independent Flip without ever triggering legacy Fullscreen Exclusive black-screen switches
	 * or capture dropouts on Alt-Tab.
	 */
	@WrapOperation(
		method = "configure",
		at = @At(
			value = "INVOKE",
			target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkCreateSwapchainKHR(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I"
		)
	)
	private int vanadium$disallowImplicitFseInBorderless(VkDevice vkDevice,
														 VkSwapchainCreateInfoKHR createInfo,
														 VkAllocationCallbacks allocator,
														 LongBuffer pSwapchain,
														 Operation<Integer> original) {
		boolean optimizeFlip = VanadiumCommon.config().borderlessFlipOptimization;
		boolean exclusive = vanadium$isExclusiveFullscreen();
		boolean disallowFse = Win32DisplayRuntime.IS_WINDOWS
			&& optimizeFlip
			&& !exclusive
			&& VulkanModernCapabilities.get().fullScreenExclusiveEnabled();
		boolean canFifoLatestReady = vanadium$surfaceSupportsFifoLatestReady
			&& VulkanModernCapabilities.get().fifoLatestReadyEnabled();
		int requestedMode = createInfo.presentMode();
		var requested = VulkanModernCapabilities.PresentMode.fromVulkan(requestedMode);
		boolean mailbox = supportedPresentModes.contains(GpuSurface.PresentMode.MAILBOX);
		boolean benchmark = Boolean.getBoolean("vanadium.bench.uncappedPresentation");
		int effectiveMode = VulkanModernCapabilities.useLatestReady(requested, mailbox, canFifoLatestReady,
			VanadiumCommon.config().backendVulkanTearFreeUncapped, benchmark)
			? KHRPresentModeFifoLatestReady.VK_PRESENT_MODE_FIFO_LATEST_READY_KHR : requestedMode;
		var gpu = VulkanModernCapabilities.get();
		boolean monitor = VanadiumCommon.config().backendVulkanMailboxUncapped
			&& requested == VulkanModernCapabilities.PresentMode.MAILBOX && mailbox
			&& VulkanMailboxMonitor.supported(Win32DisplayRuntime.IS_WINDOWS, gpu.vendorId(), gpu.deviceName(),
				exclusive, VanadiumCommon.config().backendVulkanTearFreeUncapped,
				supportedPresentModes.contains(GpuSurface.PresentMode.IMMEDIATE));
		var candidate = monitor ? new VulkanMailboxMonitor() : null;
		if (effectiveMode != requestedMode) {
			createInfo.presentMode(effectiveMode);
		}
		long prevPNext = createInfo.pNext();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			if (disallowFse) {
				VkSurfaceFullScreenExclusiveInfoEXT fseInfo = VkSurfaceFullScreenExclusiveInfoEXT.calloc(stack)
					.sType$Default()
					.pNext(createInfo.pNext())
					.fullScreenExclusive(EXTFullScreenExclusive.VK_FULL_SCREEN_EXCLUSIVE_DISALLOWED_EXT);
				createInfo.pNext(fseInfo.address());
			}
			long baseChain = createInfo.pNext();
			if (candidate != null) candidate.prepare(vkDevice, createInfo, stack, disallowFse, vanadium$lastSurfaceMinImages);
			long withoutLatency = createInfo.pNext();
			boolean latencySwapchain = VulkanNativeLowLatency.wantsLatencySwapchain();
			VkSwapchainLatencyCreateInfoNV latencyInfo = null;
			if (latencySwapchain) {
				// Lets the driver pace this swapchain with NVIDIA Reflex (VK_NV_low_latency2).
				latencyInfo = VkSwapchainLatencyCreateInfoNV.calloc(stack)
					.sType$Default()
					.pNext(withoutLatency)
					.latencyModeEnable(true);
				createInfo.pNext(latencyInfo.address());
			}
			int res = original.call(vkDevice, createInfo, allocator, pSwapchain);
			// A failed creation retires oldSwapchain. Never retry with a retired handle
			// or mask a terminal device/surface failure as an optional feature failure.
			boolean retry = createInfo.oldSwapchain() == 0L && res != VK12.VK_ERROR_DEVICE_LOST
				&& res != KHRSurface.VK_ERROR_SURFACE_LOST_KHR;
			if (res != VK12.VK_SUCCESS && retry && candidate != null && candidate.mode() >= 0) {
				VulkanModernCapabilities.LOGGER.warn("Dynamic presentation unavailable ({}), retrying fixed Mailbox", res);
				candidate.useFixedMode();
				withoutLatency = baseChain;
				createInfo.presentMode(effectiveMode);
				if (latencyInfo != null) latencyInfo.pNext(baseChain);
				else createInfo.pNext(baseChain);
				res = original.call(vkDevice, createInfo, allocator, pSwapchain);
			}
			if (res != VK12.VK_SUCCESS && latencySwapchain && createInfo.oldSwapchain() == 0L
					&& res != VK12.VK_ERROR_DEVICE_LOST && res != KHRSurface.VK_ERROR_SURFACE_LOST_KHR) {
				VulkanNativeLowLatency.disable("latency-enabled swapchain creation returned " + res);
				latencySwapchain = false;
				createInfo.pNext(withoutLatency);
				res = original.call(vkDevice, createInfo, allocator, pSwapchain);
			}
			if (res == VK12.VK_SUCCESS) VulkanNativeLowLatency.onDevice(vkDevice);
			if (res == VK12.VK_SUCCESS && latencySwapchain) {
				VulkanNativeLowLatency.onSwapchainCreated(vkDevice, pSwapchain.get(pSwapchain.position()), createInfo.imageExtent().width(), createInfo.imageExtent().height());
			}
			if (res == VK12.VK_SUCCESS) {
				vanadium$mailboxMonitor = candidate;
				var configuredMode = VulkanModernCapabilities.PresentMode.fromVulkan(effectiveMode);
				vanadium$effectiveFifoLatestReady = configuredMode == VulkanModernCapabilities.PresentMode.FIFO_LATEST_READY;
				boolean immediate = supportedPresentModes.contains(GpuSurface.PresentMode.IMMEDIATE);
				VulkanModernCapabilities.setPresentMode(configuredMode,
					VulkanModernCapabilities.mailboxChoiceApplies(requested, immediate, mailbox),
					immediate && VulkanModernCapabilities.useLatestReady(requested, mailbox, canFifoLatestReady, true, benchmark)
						&& requested == VulkanModernCapabilities.PresentMode.IMMEDIATE);
				VanadiumConfig surfaceCfg = VanadiumCommon.config();
				// Static half of vanadium$deepAcquire(): the per-frame half also needs an uncapped frame.
				boolean deepAcquireReady = SubmitDepth.ALLOWED && surfaceCfg.backendVulkanThroughputQueue
					&& surfaceCfg.backendVulkanLowLatency != VanadiumConfig.VulkanLowLatencyMode.ULTRA
					&& SubmitDepth.supportsDeepAcquire(vanadium$effectiveFifoLatestReady, vanadium$lastSurfaceMinImages, createInfo.minImageCount());
				VulkanModernCapabilities.LOGGER.info(
					"Vulkan swapchain configured: {}x{}, minImages={}, surfaceMin={}, surfaceMax={}, deepAcquire={}, presentMode={}({}), supported={}, fifoLatestReadySurface={}, fseDisallowed={}, nvReflex={}, borderless={}, capture={}",
					createInfo.imageExtent().width(), createInfo.imageExtent().height(),
					createInfo.minImageCount(), vanadium$lastSurfaceMinImages, vanadium$lastSurfaceMaxImages,
					deepAcquireReady, configuredMode, effectiveMode,
					supportedPresentModes, vanadium$surfaceSupportsFifoLatestReady, disallowFse, latencySwapchain,
					Win32DisplayRuntime.isBorderlessActive(), CaptureOptimizationService.isCaptureActive()
				);
			}
			return res;
		} finally {
			createInfo.pNext(prevPNext);
			createInfo.presentMode(requestedMode);
		}
	}

	@Unique
	private static boolean vanadium$isExclusiveFullscreen() {
		if (Win32DisplayRuntime.isBorderlessActive()) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		return mc != null && (Object) mc.getWindow() instanceof BorderlessFlipWindow window
			&& window.vanadium$isExclusiveFullscreen();
	}

	/**
	 * Experimental dual-queue present: a present-capable queue other than the graphics queue lets
	 * presents and acquires run beside submits. Images from another queue family are shared
	 * concurrently so presenting from it needs no ownership transfer.
	 */
	@WrapOperation(method = "configure", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;imageSharingMode(I)Lorg/lwjgl/vulkan/VkSwapchainCreateInfoKHR;"))
	private VkSwapchainCreateInfoKHR vanadium$shareWithPresentLane(VkSwapchainCreateInfoKHR info, int mode,
			Operation<VkSwapchainCreateInfoKHR> original, @Local(argsOnly = true) GpuSurface.Configuration config) {
		VkQueue lane = vanadium$findDualQueue(config);
		vanadium$plannedDualQueue = lane;
		if (lane == null) {
			return original.call(info, mode);
		}
		int graphicsFamily = device.graphicsQueue().queueFamilyIndex();
		int laneFamily = device.computeQueue().queueFamilyIndex();
		if (graphicsFamily == laneFamily) {
			return original.call(info, mode);
		}
		IntBuffer families = vanadium$sharedFamilies;
		if (families == null) {
			families = MemoryUtil.memAllocInt(2);
			vanadium$sharedFamilies = families;
		}
		families.put(0, graphicsFamily).put(1, laneFamily);
		return original.call(info, VK10.VK_SHARING_MODE_CONCURRENT).pQueueFamilyIndices(families);
	}

	@Unique
	private VkQueue vanadium$findDualQueue(GpuSurface.Configuration config) {
		VanadiumConfig cfg = VanadiumCommon.config();
		if (!cfg.backendVulkanDualQueuePresent || !VulkanModernCapabilities.modernSyncActive()
			|| cfg.backendVulkanLowLatency == VanadiumConfig.VulkanLowLatencyMode.ULTRA) {
			return null;
		}
		GpuSurface.PresentMode mode = config.presentMode();
		if (mode != GpuSurface.PresentMode.IMMEDIATE && mode != GpuSurface.PresentMode.MAILBOX) {
			return null;
		}
		VulkanQueue lane = device.computeQueue();
		VulkanQueue graphics = device.graphicsQueue();
		if (lane == null || lane.vkQueue() == null || graphics == null
			|| lane.vkQueue().address() == graphics.vkQueue().address()) {
			return null;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			IntBuffer supported = stack.callocInt(1);
			int result = KHRSurface.vkGetPhysicalDeviceSurfaceSupportKHR(
				device.vkDevice().getPhysicalDevice(), lane.queueFamilyIndex(), surface, supported);
			return result == VK10.VK_SUCCESS && supported.get(0) == VK10.VK_TRUE ? lane.vkQueue() : null;
		} catch (Throwable t) {
			return null;
		}
	}

	@Inject(method = "configure", at = @At("RETURN"))
	private void vanadium$noteConfigure(GpuSurface.Configuration config, CallbackInfo ci) {
		GpuSurface.PresentMode mode = config.presentMode();
		// Start Latest Ready synchronously until presents demonstrate an uncapped cadence.
		vanadium$overlap.reset();
		vanadium$lastSuboptimalReconfigNs = System.nanoTime();
		vanadium$uncappedMode = !vanadium$effectiveFifoLatestReady
			&& (mode == GpuSurface.PresentMode.IMMEDIATE || mode == GpuSurface.PresentMode.MAILBOX);
		VulkanAsyncPresenter.setSurfaceActive(vanadium$uncappedMode, swapchain != 0L && !swapchainOutOfDate);
		VkQueue lane = vanadium$plannedDualQueue;
		VkQueue activeDual = vanadium$uncappedMode && !vanadium$effectiveFifoLatestReady ? lane : null;
		if (activeDual != null) {
			VulkanAsyncPresenter.awaitIdle();
			com.vanadium.render.backend.VulkanAntiLag.disengageSync();
		}
		VulkanAsyncPresenter.setDualQueue(activeDual);
		if (lane != null && VulkanAsyncPresenter.isDualQueueActive()) {
			VulkanModernCapabilities.LOGGER.info("Vulkan dual-queue present active on queue family {}", device.computeQueue().queueFamilyIndex());
		}
		VulkanLowLatencyRuntime.reset();
		VanadiumPacerRuntime.onSurfaceConfigured();
		if (VulkanDiagTracker.ENABLED) {
			VulkanDiagTracker.notePresentMode(VulkanModernCapabilities.presentMode().name(), swapchainImages.size(),
				"requested=" + mode + ", supported=" + supportedPresentModes);
		}
	}

	@Inject(method = "acquireNextTexture", at = @At("HEAD"), cancellable = true)
	private void vanadium$deferAcquireWhenAsyncPresentActive(CallbackInfo ci) {
		VulkanDxgiAsyncPresenter.checkDevice(device.vkDevice());
		long startNs = System.nanoTime();
		vanadium$acquireStartNs = startNs;
		if (VulkanDiagTracker.ENABLED) vanadium$t0 = startNs;
		vanadium$skipPresent = false;
		vanadium$dxgiActiveThisFrame = false;
		vanadium$dxgiBlitRecorded = false;
		vanadium$dxgiSlot = -1;
		boolean captureNow = CaptureOptimizationService.isCaptureActive();
		if (vanadium$mailboxMonitor != null) {
			vanadium$mailboxMonitor.observe(startNs, !captureNow && !swapchainOutOfDate && !swapchainSuboptimal && swapchain != 0L);
		}
		// Coalesce capture transitions on the render thread and reconfigure only if desired image count changes.
		if (captureNow != vanadium$lastCaptureActive && vanadium$lastSurfaceMinImages > 0 && swapchain != 0L && !swapchainOutOfDate) {
			vanadium$lastCaptureActive = captureNow;
			int desired = CapturePacingPolicy.preferredVulkanSwapchainImages(
				vanadium$lastSurfaceMinImages, vanadium$lastSurfaceMaxImages,
				vanadium$lastVanillaRequestedImages, vanadium$requestedUncapped,
				Win32DisplayRuntime.isBorderlessActive(), captureNow);
			if (desired != vanadium$lastRequestedImageCount) {
				Minecraft mc = Minecraft.getInstance();
				if (mc != null) {
					mc.invalidateSurfaceConfiguration();
				}
			}
		}
		if (vanadium$canUseDxgiPresent()) {
			Minecraft mc = Minecraft.getInstance();
			long winHandle = mc != null && mc.getWindow() != null ? mc.getWindow().handle() : 0L;
			if (!VulkanDxgiAsyncPresenter.ownsCurrentFrame()) {
				// Finish in-flight WSI worker ops without discarding pre-acquired WSI images;
				// SwapchainAcquireQueue retains them so returning to WSI never strands images.
				VulkanAsyncPresenter.awaitIdle();
				if (com.vanadium.render.backend.VulkanAntiLag.pacingActive()) {
					com.vanadium.render.backend.VulkanAntiLag.disengageSync();
				}
			}
			int slot = VulkanDxgiAsyncPresenter.prepareFrame(winHandle, device, swapchainWidth, swapchainHeight);
			if (slot >= 0) {
				vanadium$dxgiSlot = slot;
				vanadium$dxgiActiveThisFrame = true;
				vanadium$dxgiHandoffPending = true;
				VulkanAsyncPresenter.setDeepPipeline(true);
				long elapsed = System.nanoTime() - startNs;
				if (FrameStallDiagnostics.isEnabled()) {
					FrameStallDiagnostics.addAcquireNs(elapsed);
				}
				if (elapsed >= VANADIUM$ACQUIRE_BLOCK_THRESHOLD_NS) {
					VanadiumPacerRuntime.recordSurfaceAcquireWait(elapsed);
				}
				if (VulkanDiagTracker.ENABLED) {
					VulkanDiagTracker.recordAcquire(elapsed);
				}
				ci.cancel();
				return;
			}
		}
		vanadium$handoffDxgiToNativeBeforeWsi(vanadium$dxgiHandoffReason());
		if (eatenException == null && !swapchainOutOfDate && !swapchainSuboptimal
			&& VulkanAsyncPresenter.hasPendingAcquire()) {
			// Image is already pre-acquired (or being pre-acquired) off-thread;
			// defer harvesting until blitFromTexture() so CPU frame extraction/rendering runs in parallel!
			vanadium$deferredAcquire = true;
			if (VulkanDiagTracker.ENABLED) {
				VulkanDiagTracker.recordAcquire(System.nanoTime() - vanadium$t0);
			}
			ci.cancel();
			return;
		}
		if (vanadium$drainAcquire(VulkanQueueWait.LIVE_DRAIN_WAIT_NS) < 0) {
			swapchainSuboptimal = true;
			swapchainOutOfDate = true;
			VulkanAsyncPresenter.setSurfaceActive(false, false);
			if (eatenException == null) {
				eatenException = new SurfaceException("Timed out draining Vulkan acquire semaphores");
			}
		}
	}

	/**
	 * Applies the same 1 s bounded timeout and recoverable {@link SurfaceException} recovery to
	 * synchronous vanilla {@code vkAcquireNextImageKHR} calls (matching 26.4+ behavior on 26.2/26.3,
	 * where vanilla otherwise throws fatal {@code IllegalStateException} after 5 s).
	 */
	@Redirect(
		method = "acquireNextTexture",
		at = @At(
			value = "INVOKE",
			target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkAcquireNextImageKHR(Lorg/lwjgl/vulkan/VkDevice;JJJJLjava/nio/IntBuffer;)I"
		)
	)
	private int vanadium$boundedSyncAcquire(VkDevice vkDevice, long swapchainHandle, long timeoutNs,
			long semaphore, long fence, IntBuffer pImageIndex) {
		long boundedTimeout = Math.min(timeoutNs, VulkanAsyncPresenter.acquireTimeoutNs());
		int res = KHRSwapchain.vkAcquireNextImageKHR(vkDevice, swapchainHandle, boundedTimeout, semaphore, fence, pImageIndex);
		int mapped = VulkanAsyncPresenter.mapSyncAcquireResult(res);
		if (res == VK12.VK_TIMEOUT) {
			VanadiumCommon.LOGGER.warn("Timed out acquiring Vulkan swapchain image synchronously ({} ms); marking swapchain out of date for recovery",
				boundedTimeout / 1_000_000L);
			VulkanAsyncPresenter.setSurfaceActive(false, false);
		}
		return mapped;
	}

	@Inject(method = "acquireNextTexture", at = @At("RETURN"))
	private void vanadium$diagAcquireEnd(CallbackInfo ci) {
		long elapsed = System.nanoTime() - vanadium$acquireStartNs;
		if (FrameStallDiagnostics.isEnabled()) {
			FrameStallDiagnostics.addAcquireNs(elapsed);
		}
		if (elapsed >= VANADIUM$ACQUIRE_BLOCK_THRESHOLD_NS) {
			VanadiumPacerRuntime.recordSurfaceAcquireWait(elapsed);
		}
		if (VulkanDiagTracker.ENABLED) VulkanDiagTracker.recordAcquire(elapsed);
	}

	@Inject(method = "blitFromTexture", at = @At("HEAD"), cancellable = true)
	private void vanadium$finishDeferredAcquireBeforeBlit(CommandEncoderBackend encoderBackend,
														  GpuTextureView source, CallbackInfo ci) {
		vanadium$blitDiagRecorded = false;
		if (VulkanDiagTracker.ENABLED) vanadium$t0 = System.nanoTime();
		if (!vanadium$dxgiActiveThisFrame) {
			VulkanAsyncPresenter.preWakeSubmitLane();
		}
		if (vanadium$dxgiActiveThisFrame && vanadium$dxgiSlot >= 0) {
			vanadium$dxgiBlitRecorded = false;
			VulkanDxgiAsyncPresenter.pollReadyFrames();
			long dxImg = VulkanDxgiAsyncPresenter.vkImage(vanadium$dxgiSlot);
			boolean extentMatches = source != null
				&& source.getWidth(0) == swapchainWidth
				&& source.getHeight(0) == swapchainHeight;
			if (dxImg != 0L
				&& extentMatches
				&& encoderBackend instanceof VulkanEncoderBridge bridge
				&& source.texture() instanceof VulkanGpuTexture vkSource
				&& vanadium$ensureBlitScratch()
				&& vanadium$ensureDxBlitScratch(device.graphicsQueue().queueFamilyIndex())) {
				long tlSem = bridge.vanadium$submitSemaphore();
				long tlIdx = bridge.vanadium$currentSubmitIndex();
				if (tlSem == 0L || tlIdx <= 0L) {
					VulkanDxgiAsyncPresenter.failAndDisable("invalid timeline semaphore/index (sem=" + tlSem + ", idx=" + tlIdx + ")");
				} else {
					bridge.vanadium$prepareForBlit();
					vanadium$encoder = bridge;
					VkCommandBuffer cmd = bridge.vanadium$commandBuffer();
					int w = swapchainWidth;
					int h = swapchainHeight;
					int mip = source.baseMipLevel();
					if (w != vanadium$lastBlitW || h != vanadium$lastBlitH || mip != vanadium$lastBlitMip) {
						VkImageBlit region = vanadium$blitRegion;
						region.srcSubresource().mipLevel(mip);
						region.srcOffsets(1).set(w, h, 1);
						region.dstOffsets(0).set(0, h, 0);
						region.dstOffsets(1).set(w, 0, 1);
						vanadium$lastBlitW = w;
						vanadium$lastBlitH = h;
						vanadium$lastBlitMip = mip;
					}
					vanadium$dxBlitBarrierIn.image(dxImg);
					vanadium$dxBlitBarrierOut.image(dxImg);
					KHRSynchronization2.nvkCmdPipelineBarrier2KHR(cmd, vanadium$dxBlitDepInAddr);
					VK12.nvkCmdBlitImage(
						cmd,
						vkSource.vkImage(),
						VK10.VK_IMAGE_LAYOUT_GENERAL,
						dxImg,
						VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
						1,
						vanadium$blitRegionAddr,
						VK10.VK_FILTER_NEAREST
					);
					KHRSynchronization2.nvkCmdPipelineBarrier2KHR(cmd, vanadium$dxBlitDepOutAddr);
					bridge.vanadium$writeFrameEndTimestamp(cmd);
					vanadium$dxgiSubmitIndex = tlIdx;
					vanadium$dxgiTimelineSem = tlSem;
					vanadium$dxgiBlitRecorded = true;
					vanadium$dxgiMismatchStreak = 0;
					vanadium$recordFastBlitDiag();
					ci.cancel();
					return;
				}
			} else if (dxImg == 0L || extentMatches) {
				// Extent mismatch (e.g. mod-resized render target during video export) is transient:
				// fall back to native WSI for this frame only without permanently disabling DXGI.
				vanadium$dxgiMismatchStreak = 0;
				VulkanDxgiAsyncPresenter.failAndDisable("blit preconditions not met");
			} else {
				// After 3 consecutive mismatched frames (sustained resize like video export), enter
				// a transient cooldown so subsequent frames stay directly on native WSI without
				// paying per-frame DXGI slot setup/drain overhead.
				if (++vanadium$dxgiMismatchStreak >= 3) {
					vanadium$dxgiMismatchStreak = 0;
					VulkanDxgiAsyncPresenter.enterTransientCooldown("sustained render target extent mismatch");
				}
			}
			vanadium$dxgiActiveThisFrame = false;
			vanadium$dxgiBlitRecorded = false;
			vanadium$dxgiSlot = -1;
			vanadium$handoffDxgiToNativeBeforeWsi("blitFallback");
			// Acquire a native swapchain image so this frame renders and presents cleanly instead of dropping.
			vanadium$forceNativeAcquire = true;
			try {
				acquireNextTexture();
			} catch (SurfaceException e) {
				eatenException = e;
				vanadium$skipPresent = true;
				vanadium$recordFastBlitDiag();
				ci.cancel();
				return;
			} finally {
				vanadium$forceNativeAcquire = false;
			}
		}
		if (vanadium$deferredAcquire) {
			vanadium$deferredAcquire = false;

			// Pops an image acquired a frame ago in two-deep mode, or waits for the oldest acquire.
			long harvestStartNs = System.nanoTime();
			VulkanAsyncPresenter.harvest();
			int acquiredSem = VulkanAsyncPresenter.acquiredSemIndex();
			int popped = VulkanAsyncPresenter.acquireResult();
			boolean signaled = VulkanAsyncPresenter.acquired()
				&& (popped == VK12.VK_SUCCESS || popped == KHRSwapchain.VK_SUBOPTIMAL_KHR);
			if (acquiredSem >= 0) {
				vanadium$semaphores().acquired(acquiredSem, signaled);
			}
			long harvestWaitNs = System.nanoTime() - harvestStartNs;
			if (VulkanDiagTracker.ENABLED) {
				VulkanDiagTracker.recordHarvest(harvestWaitNs);
			}
			if (harvestWaitNs >= VANADIUM$ACQUIRE_BLOCK_THRESHOLD_NS) {
				VanadiumPacerRuntime.recordSurfaceAcquireWait(harvestWaitNs);
			}
			int presRes = VulkanAsyncPresenter.presentResult();
			if (presRes == KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR) {
				swapchainSuboptimal = true;
				swapchainOutOfDate = true;
				VulkanAsyncPresenter.setSurfaceActive(false, false);
				eatenException = new SurfaceException("Failed to present image, swapchain out of date");
				if (signaled) {
					// An image acquired before that present failed: wait its semaphore off at the drain.
					vanadium$queueDrain(acquiredSem);
				}
				vanadium$skipPresent = true;
				vanadium$recordFastBlitDiag();
				ci.cancel();
				return;
			}
			if (presRes == KHRSwapchain.VK_SUBOPTIMAL_KHR) {
				vanadium$noteSuboptimal();
			} else if (presRes != VK12.VK_SUCCESS) {
				VulkanUtils.crashIfFailure(device, presRes, "Failed to present image");
			}

			if (!VulkanAsyncPresenter.acquired()) {
				vanadium$skipPresent = true;
				vanadium$recordFastBlitDiag();
				ci.cancel();
				return;
			}

			int acqRes = VulkanAsyncPresenter.acquireResult();
			if (acqRes == VK12.VK_TIMEOUT) {
				// Match 26.4+ vanilla recovery: mark swapchain out of date instead of crashing on transient acquire timeout.
				VanadiumCommon.LOGGER.warn("Timed out acquiring Vulkan swapchain image; marking swapchain out of date for recovery");
				swapchainSuboptimal = true;
				swapchainOutOfDate = true;
				VulkanAsyncPresenter.setSurfaceActive(false, false);
				eatenException = new SurfaceException("Timed out whilst acquiring next image");
				currentImageIndex = -1;
				vanadium$skipPresent = true;
				vanadium$recordFastBlitDiag();
				ci.cancel();
				return;
			}
			currentImageIndex = VulkanAsyncPresenter.acquiredImageIndex();
			currentAcquireSemaphore = acquiredSem;
			if (acqRes == KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR) {
				swapchainSuboptimal = true;
				swapchainOutOfDate = true;
				VulkanAsyncPresenter.setSurfaceActive(false, false);
				eatenException = new SurfaceException("Failed to acquire image, swapchain out of date");
				currentImageIndex = -1;
				vanadium$skipPresent = true;
				vanadium$recordFastBlitDiag();
				ci.cancel();
				return;
			}
			if (acqRes == KHRSwapchain.VK_SUBOPTIMAL_KHR) {
				vanadium$noteSuboptimal();
			} else {
				VulkanUtils.crashIfFailure(device, acqRes, "Failed to acquire image");
			}
		}

		// Fast in-place blit directly onto the encoder's active command buffer using one persistent
		// native scratch block: avoids allocating/beginning/ending a second transient VkCommandBuffer
		// and 3 MemoryStack pushes on every frame while preserving exact Vulkan synchronization.
		if (VulkanModernCapabilities.modernSyncActive()
			&& !swapchainOutOfDate
			&& currentImageIndex >= 0
			&& currentImageIndex < swapchainImages.size()
			&& encoderBackend instanceof VulkanCommandEncoder vkEncoder
			&& encoderBackend instanceof VulkanEncoderBridge bridge
			&& source != null
			&& source.texture() instanceof VulkanGpuTexture vkSource
			&& vanadium$ensureBlitScratch()) {
			long swapImage = swapchainImages.getLong(currentImageIndex);
			vanadium$blitBarrierIn.image(swapImage);
			vanadium$blitBarrierOut.image(swapImage);
			int w = Math.min(swapchainWidth, source.getWidth(0));
			int h = Math.min(swapchainHeight, source.getHeight(0));
			int mip = source.baseMipLevel();
			if (w != vanadium$lastBlitW || h != vanadium$lastBlitH || mip != vanadium$lastBlitMip) {
				VkImageBlit region = vanadium$blitRegion;
				region.srcSubresource().mipLevel(mip);
				region.srcOffsets(1).set(w, h, 1);
				region.dstOffsets(0).set(0, h, 0);
				region.dstOffsets(1).set(w, 0, 1);
				vanadium$lastBlitW = w;
				vanadium$lastBlitH = h;
				vanadium$lastBlitMip = mip;
			}
			// Single-stage submit: attach the acquireSemaphore wait onto stage 0 so the blit
			// records directly onto the already-open frame command buffer (1 CB, submitCount = 1),
			// falling back cleanly to a second stage if stage 0 already has signals. Using BLIT_BIT
			// avoids stalling earlier COPY/CLEAR commands in the same batch on swapchain acquire.
			long blitStage = VANADIUM$BLIT_WAIT_STAGE
				? KHRSynchronization2.VK_PIPELINE_STAGE_2_BLIT_BIT_KHR
				: KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR;
			bridge.vanadium$waitSemaphoreSingleStage(
				acquireSemaphores[currentAcquireSemaphore],
				0L,
				blitStage
			);
			vanadium$encoder = bridge;
			vanadium$semaphores().waitedBy(currentAcquireSemaphore, bridge.vanadium$currentSubmitIndex());
			VkCommandBuffer cmd = bridge.vanadium$commandBuffer();
			KHRSynchronization2.nvkCmdPipelineBarrier2KHR(cmd, vanadium$blitDepInAddr);
			VK12.nvkCmdBlitImage(
				cmd,
				vkSource.vkImage(),
				VK10.VK_IMAGE_LAYOUT_GENERAL,
				swapImage,
				VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
				1,
				vanadium$blitRegionAddr,
				VK10.VK_FILTER_NEAREST
			);
			KHRSynchronization2.nvkCmdPipelineBarrier2KHR(cmd, vanadium$blitDepOutAddr);
			bridge.vanadium$writeFrameEndTimestamp(cmd);
			vkEncoder.signalSemaphore(
				presentSemaphores[currentImageIndex],
				0L,
				KHRSynchronization2.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR
			);
			vanadium$recordFastBlitDiag();
			ci.cancel();
		}
	}

	@Unique
	private void vanadium$recordFastBlitDiag() {
		if (VulkanDiagTracker.ENABLED) {
			vanadium$blitDiagRecorded = true;
			VulkanDiagTracker.recordBlit(System.nanoTime() - vanadium$t0);
		}
	}

	@Unique
	private void vanadium$noteSuboptimal() {
		long now = System.nanoTime();
		if (now - vanadium$lastSuboptimalReconfigNs < VANADIUM$SUBOPTIMAL_COOLDOWN_NS) {
			return;
		}
		vanadium$lastSuboptimalReconfigNs = now;
		swapchainSuboptimal = true;
		Minecraft mc = Minecraft.getInstance();
		if (mc != null) {
			mc.invalidateSurfaceConfiguration();
		}
	}

	/**
	 * Prevents transient Windows 11 DWM borderless/overlay {@code VK_SUBOPTIMAL_KHR} status flips
	 * from triggering back-to-back {@code destroySwapchain()} / {@code vkQueueWaitIdle()} stalls
	 * on every frame while still allowing genuine {@code VK_ERROR_OUT_OF_DATE_KHR} or resize
	 * invalidations to reconfigure immediately.
	 */
	@Inject(method = "isSuboptimal", at = @At("HEAD"), cancellable = true)
	private void vanadium$throttleSuboptimalReconfig(CallbackInfoReturnable<Boolean> cir) {
		if (swapchainSuboptimal && !swapchainOutOfDate
			&& System.nanoTime() - vanadium$lastSuboptimalReconfigNs < VANADIUM$SUBOPTIMAL_COOLDOWN_NS) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "blitFromTexture", at = @At("RETURN"))
	private void vanadium$diagBlitEnd(CallbackInfo ci) {
		if (VulkanDiagTracker.ENABLED && !vanadium$blitDiagRecorded) {
			VulkanDiagTracker.recordBlit(System.nanoTime() - vanadium$t0);
		}
	}

	/**
	 * Records the Reflex end-of-frame GPU timestamp right before the swapchain blit command buffer
	 * closes, inside the same submit batch and before the present semaphore signal.
	 */
	@WrapOperation(
		method = "blitFromTexture",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VK12;vkEndCommandBuffer(Lorg/lwjgl/vulkan/VkCommandBuffer;)I")
	)
	private int vanadium$writeEndTimestampBeforeBlitClose(VkCommandBuffer cmd, Operation<Integer> original,
														  @Local(argsOnly = true) CommandEncoderBackend encoderBackend) {
		if (encoderBackend instanceof VulkanEncoderBridge bridge) {
			bridge.vanadium$writeFrameEndTimestamp(cmd);
		}
		return original.call(cmd);
	}

	@Inject(method = "present", at = @At("HEAD"), cancellable = true)
	private void vanadium$asyncPresentAndPreAcquire(CallbackInfo ci) {
		long presStart = (VulkanDiagTracker.ENABLED || FrameStallDiagnostics.isEnabled()) ? System.nanoTime() : 0L;
		vanadium$presentStartNs = presStart;
		if (VulkanDiagTracker.ENABLED) vanadium$t0 = presStart;
		if (vanadium$dxgiActiveThisFrame) {
			vanadium$dxgiActiveThisFrame = false;
			int slot = vanadium$dxgiSlot;
			vanadium$dxgiSlot = -1;
			boolean recorded = vanadium$dxgiBlitRecorded;
			vanadium$dxgiBlitRecorded = false;
			if (recorded && slot >= 0 && vanadium$dxgiTimelineSem != 0L && vanadium$dxgiSubmitIndex > 0L) {
				boolean promptDisplay = VanadiumPacerRuntime.needsDxgiPromptDisplay(Minecraft.getInstance());
				VulkanDxgiAsyncPresenter.commitFrame(slot, vanadium$dxgiTimelineSem, vanadium$dxgiSubmitIndex, promptDisplay);
				VulkanAsyncPresenter.setDeepPipeline(true);
			} else {
				VulkanDxgiAsyncPresenter.noteNativeFrame();
				VulkanAsyncPresenter.setDeepPipeline(false);
			}
			if (presStart != 0L) {
				long elapsed = System.nanoTime() - presStart;
				if (FrameStallDiagnostics.isEnabled()) FrameStallDiagnostics.addCommitNs(elapsed);
				if (VulkanDiagTracker.ENABLED) VulkanDiagTracker.recordPresent(elapsed);
			}
			ci.cancel();
			return;
		}
		VulkanDxgiAsyncPresenter.checkDevice(device.vkDevice());
		if (vanadium$skipPresent) {
			VulkanAsyncPresenter.setDeepPipeline(false);
			vanadium$skipPresent = false;
			currentImageIndex = -1;
			VulkanNativeLowLatency.skipPresent();
			if (presStart != 0L) {
				long elapsed = System.nanoTime() - presStart;
				if (FrameStallDiagnostics.isEnabled()) FrameStallDiagnostics.addCommitNs(elapsed);
				if (VulkanDiagTracker.ENABLED) VulkanDiagTracker.recordPresent(elapsed);
			}
			ci.cancel();
			return;
		}
		// The preceding pre-acquire has been consumed by blit. Switching here
		// leaves that image and its semaphore alone. A synchronous present below
		// always drains this frame's queued submit before touching the queue.
		if (vanadium$effectiveFifoLatestReady && vanadium$requestedUncapped && VulkanAsyncPresenter.isEnabled()) {
			boolean ready = !swapchainOutOfDate && !swapchainSuboptimal && swapchain != 0L;
			int hz = ready ? VanadiumPacerRuntime.latestReadyOverlapRefreshHz() : 0;
			boolean overlap = vanadium$overlap.onPresent(hz > 0 ? System.nanoTime() : 0L, hz,
				VanadiumPacerRuntime.surfaceAcquireWaitNs());
			if (overlap != vanadium$uncappedMode) {
				vanadium$uncappedMode = overlap;
				VanadiumPacerRuntime.onLatestReadyOverlapChanged();
				VulkanAsyncPresenter.setSurfaceActive(overlap, ready);
			}
		}
		if (vanadium$uncappedMode && VulkanAsyncPresenter.isEnabled()
			&& !swapchainOutOfDate && !swapchainSuboptimal
			&& swapchain != 0L && currentImageIndex >= 0 && currentImageIndex < presentSemaphores.length) {
			int imgIdx = currentImageIndex;
			long presentSem = presentSemaphores[imgIdx];
			currentImageIndex = -1;

			// Keep one image acquired ahead, or two/three on uncapped throughput frames so the next
			// blit pops an image acquired earlier instead of waiting on this present.
			int desired = vanadium$deepAcquireDepth();
			int outstanding = VulkanAsyncPresenter.outstandingAcquires();
			AcquireSemaphorePool pool = vanadium$semaphores();
			int semIdx = outstanding < desired ? vanadium$reserveAcquireSemaphore(pool) : -1;
			VulkanAsyncPresenter.refreshArrivalRecording();
			VulkanAsyncPresenter.dispatch(device.vkDevice(), presentQueue, swapchain, presentSem, imgIdx,
				semIdx >= 0 ? acquireSemaphores[semIdx] : 0L, semIdx, VulkanNativeLowLatency.takePresentId(),
				vanadium$mailboxMonitor == null ? -1 : vanadium$mailboxMonitor.mode());
			if (semIdx >= 0) {
				outstanding++;
			}
			while (outstanding < desired) {
				int extra = vanadium$reserveAcquireSemaphore(pool);
				if (extra < 0) {
					break;
				}
				VulkanAsyncPresenter.enqueueAcquire(device.vkDevice(), swapchain, acquireSemaphores[extra], extra);
				outstanding++;
			}
			VulkanAsyncPresenter.setDeepPipeline(desired >= 2 && outstanding >= 2);
			if (presStart != 0L) {
				long elapsed = System.nanoTime() - presStart;
				if (FrameStallDiagnostics.isEnabled()) FrameStallDiagnostics.addCommitNs(elapsed);
				if (VulkanDiagTracker.ENABLED) VulkanDiagTracker.recordPresent(elapsed);
			}
			ci.cancel();
			return;
		}
		VulkanAsyncPresenter.setDeepPipeline(false);
		// VSync / fallback: vanilla vkQueuePresentKHR runs here, so drain queued submits first.
		VulkanAsyncPresenter.awaitIdle();
	}

	@Unique
	private int vanadium$reserveAcquireSemaphore(AcquireSemaphorePool pool) {
		int index = pool.reserve(vanadium$completedSubmit(false));
		return index >= 0 ? index : pool.reserve(vanadium$completedSubmit(true));
	}

	/** VSync / fallback present on the render thread: tags it for NVIDIA Reflex like the async path does. */
	@WrapOperation(
		method = "present",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkQueuePresentKHR(Lorg/lwjgl/vulkan/VkQueue;Lorg/lwjgl/vulkan/VkPresentInfoKHR;)I")
	)
	private int vanadium$tagReflexPresent(VkQueue queue, VkPresentInfoKHR info, Operation<Integer> original) {
		long presentId = VulkanNativeLowLatency.takePresentId();
		int mode = vanadium$mailboxMonitor == null ? -1 : vanadium$mailboxMonitor.mode();
		boolean tagId = presentId != 0 && VulkanNativeLowLatency.chainsPresentIds();
		if (mode < 0 && !tagId) {
			if (presentId != 0L) VulkanNativeLowLatency.markPresent(presentId, true);
			return original.call(queue, info);
		}
		long prevPNext = info.pNext();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			if (tagId) {
				info.pNext(VkPresentIdKHR.calloc(stack).sType$Default().pNext(prevPNext)
					.swapchainCount(1).pPresentIds(stack.longs(presentId)).address());
			}
			if (mode >= 0) {
				info.pNext(org.lwjgl.vulkan.VkSwapchainPresentModeInfoKHR.calloc(stack).sType$Default()
					.pNext(info.pNext()).pPresentModes(stack.ints(mode)).address());
			}
			if (presentId != 0L) VulkanNativeLowLatency.markPresent(presentId, true);
			int res = original.call(queue, info);
			if (tagId) VulkanNativeLowLatency.markPresent(presentId, false);
			return res;
		} finally {
			info.pNext(prevPNext);
		}
	}

	@Inject(method = "present", at = @At("RETURN"))
	private void vanadium$diagPresentEnd(CallbackInfo ci) {
		if (!vanadium$dxgiActiveThisFrame && VulkanDxgiAsyncPresenter.needsDrainForNative()) {
			// Native WSI just updated the parent window; hide DXGI child cleanly with zero flash.
			VulkanDxgiAsyncPresenter.hideAndDrain();
		}
		long presStart = vanadium$presentStartNs;
		if (presStart != 0L) {
			long elapsed = System.nanoTime() - presStart;
			if (FrameStallDiagnostics.isEnabled()) FrameStallDiagnostics.addCommitNs(elapsed);
			if (VulkanDiagTracker.ENABLED) VulkanDiagTracker.recordPresent(elapsed);
		}
	}

	@WrapOperation(
		method = "blitFromTexture",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vulkan/VulkanCommandEncoder;waitSemaphore(JJJ)V")
	)
	private void vanadium$narrowAcquireWaitStage(VulkanCommandEncoder encoder, long sem, long value, long stageMask, Operation<Void> original) {
		long narrowed = VulkanModernCapabilities.modernSyncActive()
			? KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR
			: stageMask;
		original.call(encoder, sem, value, narrowed);
		if ((Object) encoder instanceof VulkanEncoderBridge bridge) {
			vanadium$encoder = bridge;
			if (currentAcquireSemaphore >= 0 && currentAcquireSemaphore < acquireSemaphores.length
				&& acquireSemaphores[currentAcquireSemaphore] == sem) {
				vanadium$semaphores().waitedBy(currentAcquireSemaphore, bridge.vanadium$currentSubmitIndex());
			}
		}
	}

	@WrapOperation(
		method = "blitFromTexture",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkImageMemoryBarrier2$Buffer;srcStageMask(J)Lorg/lwjgl/vulkan/VkImageMemoryBarrier2$Buffer;", ordinal = 0)
	)
	private VkImageMemoryBarrier2.Buffer vanadium$chainAcquireTransitionSrcStage(VkImageMemoryBarrier2.Buffer barrier, long srcStage, Operation<VkImageMemoryBarrier2.Buffer> original) {
		// Chains the UNDEFINED -> TRANSFER_DST layout transition after our TRANSFER acquire-semaphore wait.
		return original.call(barrier, VulkanModernCapabilities.modernSyncActive()
			? KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR
			: srcStage);
	}

	@WrapOperation(
		method = "blitFromTexture",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkImageMemoryBarrier2$Buffer;dstStageMask(J)Lorg/lwjgl/vulkan/VkImageMemoryBarrier2$Buffer;", ordinal = 1)
	)
	private VkImageMemoryBarrier2.Buffer vanadium$narrowPresentTransitionDstStage(VkImageMemoryBarrier2.Buffer barrier, long dstStage, Operation<VkImageMemoryBarrier2.Buffer> original) {
		// Chain the PRESENT_SRC layout transition into vanilla's TRANSFER present-semaphore signal.
		return original.call(barrier, VulkanModernCapabilities.modernSyncActive()
			? KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR
			: dstStage);
	}

	@WrapOperation(
		method = "blitFromTexture",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkMemoryBarrier2$Buffer;srcAccessMask(J)Lorg/lwjgl/vulkan/VkMemoryBarrier2$Buffer;")
	)
	private VkMemoryBarrier2.Buffer vanadium$narrowPostBlitSrcAccess(VkMemoryBarrier2.Buffer barrier, long srcAccess, Operation<VkMemoryBarrier2.Buffer> original) {
		return original.call(barrier, VulkanModernCapabilities.modernSyncActive() ? 0L : srcAccess);
	}

	@WrapOperation(
		method = "blitFromTexture",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkMemoryBarrier2$Buffer;dstStageMask(J)Lorg/lwjgl/vulkan/VkMemoryBarrier2$Buffer;")
	)
	private VkMemoryBarrier2.Buffer vanadium$narrowPostBlitDstStage(VkMemoryBarrier2.Buffer barrier, long dstStage, Operation<VkMemoryBarrier2.Buffer> original) {
		return original.call(barrier, VulkanModernCapabilities.modernSyncActive()
			? (KHRSynchronization2.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT_KHR
				| KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR)
			: dstStage);
	}

	@WrapOperation(
		method = "blitFromTexture",
		at = @At(value = "INVOKE", target = "Lorg/lwjgl/vulkan/VkMemoryBarrier2$Buffer;dstAccessMask(J)Lorg/lwjgl/vulkan/VkMemoryBarrier2$Buffer;")
	)
	private VkMemoryBarrier2.Buffer vanadium$narrowPostBlitDstAccess(VkMemoryBarrier2.Buffer barrier, long dstAccess, Operation<VkMemoryBarrier2.Buffer> original) {
		return original.call(barrier, VulkanModernCapabilities.modernSyncActive() ? 0L : dstAccess);
	}
}
