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
import com.vanadium.render.backend.VulkanEncoderBridge;
import com.vanadium.render.backend.VulkanLowLatencyRuntime;
import com.vanadium.render.pacing.CaptureOptimizationService;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.backend.VulkanDiagTracker;
import com.vanadium.render.backend.VulkanModernCapabilities;
import com.vanadium.render.backend.VulkanNativeLowLatency;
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

	@Unique private static final long VANADIUM$ACQUIRE_BLOCK_THRESHOLD_NS = 150_000L;
	@Unique private static final long VANADIUM$SUBOPTIMAL_COOLDOWN_NS = 2_000_000_000L;

	@Unique private long vanadium$t0;
	@Unique private long vanadium$acquireStartNs;
	@Unique private boolean vanadium$uncappedMode;
	@Unique private final LatestReadyOverlap vanadium$overlap = new LatestReadyOverlap();
	/** Which acquire semaphores are free; sized lazily to {@code acquireSemaphores}. */
	@Unique private AcquireSemaphorePool vanadium$semaphores;
	/** Acquired images no blit will consume: their semaphores are waited on at the next drain. */
	@Unique private final int[] vanadium$drainSemaphores = new int[SwapchainAcquireQueue.CAPACITY * 2];
	@Unique private int vanadium$drainCount;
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
	private void vanadium$queueDrain(int semaphoreIndex) {
		if (vanadium$drainCount < vanadium$drainSemaphores.length) {
			vanadium$drainSemaphores[vanadium$drainCount++] = semaphoreIndex;
		}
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
	 * vanilla's acquire cursor at a semaphore nothing waits on.
	 */
	@Unique
	private void vanadium$drainAcquire() {
		VulkanAsyncPresenter.setDeepPipeline(false);
		AcquireSemaphorePool pool = vanadium$semaphores();
		VulkanAsyncPresenter.drainAcquires(vanadium$drainSink, sem -> pool.acquired(sem, false));
		int count = vanadium$drainCount;
		vanadium$drainCount = 0;
		if (count > 0) {
			// Waiting is the only way to unsignal a binary semaphore. Idle the queue so every
			// earlier wait has completed too.
			try (MemoryStack stack = MemoryStack.stackPush()) {
				VkSemaphoreSubmitInfo.Buffer wait = VkSemaphoreSubmitInfo.calloc(count, stack);
				for (int i = 0; i < count; i++) {
					wait.get(i).sType$Default().semaphore(acquireSemaphores[vanadium$drainSemaphores[i]])
						.stageMask(KHRSynchronization2.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR);
				}
				VkSubmitInfo2.Buffer submit = VkSubmitInfo2.calloc(1, stack)
					.sType$Default().pWaitSemaphoreInfos(wait);
				int result = KHRSynchronization2.vkQueueSubmit2KHR(device.graphicsQueue().vkQueue(), submit, 0L);
				VulkanUtils.crashIfFailure(device, result, "Failed to drain acquired image");
				device.graphicsQueue().waitIdle();
			}
			pool.idle();
		}
		int free = pool.nextFree(vanadium$completedSubmit(false));
		if (free < 0) {
			free = pool.nextFree(vanadium$completedSubmit(true));
		}
		if (free < 0) {
			device.graphicsQueue().waitIdle();
			pool.idle();
			free = 0;
		}
		currentAcquireSemaphore = pool.vanillaCursorFor(free);
		vanadium$deferredAcquire = false;
	}

	@Inject(method = {"destroySwapchain", "close"}, at = @At("HEAD"))
	private void vanadium$drainAsyncBeforeDestroy(CallbackInfo ci) {
		vanadium$drainAcquire();
		VulkanAsyncPresenter.setDualQueue(null);
		vanadium$skipPresent = false;
		vanadium$lastRequestedImageCount = 0;
		vanadium$overlap.reset();
		vanadium$uncappedMode = false;
		vanadium$effectiveFifoLatestReady = false;
		VulkanModernCapabilities.setPresentMode(VulkanModernCapabilities.PresentMode.UNKNOWN);
		VulkanAsyncPresenter.setSurfaceActive(false, false);
		VulkanNativeLowLatency.onSwapchainDestroyed();
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void vanadium$releaseNativeLowLatency(CallbackInfo ci) {
		VulkanNativeLowLatency.onSurfaceClosed();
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
		VkImageMemoryBarrier2 bIn = VkImageMemoryBarrier2.create(mem + offBarrierIn)
			.sType$Default()
			.srcStageMask(KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR)
			.srcAccessMask(0L)
			.dstStageMask(KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR)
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
			.srcStageMask(KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR)
			.srcAccessMask(KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR)
			.dstStageMask(KHRSynchronization2.VK_PIPELINE_STAGE_2_NONE_KHR)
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
			.srcStageMask(KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR)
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
			long withoutLatency = createInfo.pNext();
			boolean latencySwapchain = VulkanNativeLowLatency.wantsLatencySwapchain();
			if (latencySwapchain) {
				// Lets the driver pace this swapchain with NVIDIA Reflex (VK_NV_low_latency2).
				VkSwapchainLatencyCreateInfoNV latencyInfo = VkSwapchainLatencyCreateInfoNV.calloc(stack)
					.sType$Default()
					.pNext(withoutLatency)
					.latencyModeEnable(true);
				createInfo.pNext(latencyInfo.address());
			}
			int res = original.call(vkDevice, createInfo, allocator, pSwapchain);
			if (res != VK12.VK_SUCCESS && latencySwapchain) {
				VulkanNativeLowLatency.disable("latency-enabled swapchain creation returned " + res);
				latencySwapchain = false;
				createInfo.pNext(withoutLatency);
				res = original.call(vkDevice, createInfo, allocator, pSwapchain);
			}
			if (res == VK12.VK_SUCCESS) VulkanNativeLowLatency.onDevice(vkDevice);
			if (res == VK12.VK_SUCCESS && latencySwapchain) {
				VulkanNativeLowLatency.onSwapchainCreated(vkDevice, pSwapchain.get(pSwapchain.position()));
			}
			if (res == VK12.VK_SUCCESS) {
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
		if (!VanadiumCommon.config().backendVulkanDualQueuePresent || !VulkanModernCapabilities.modernSyncActive()) {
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
		VulkanAsyncPresenter.setDualQueue(vanadium$uncappedMode && !vanadium$effectiveFifoLatestReady ? lane : null);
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
		long startNs = System.nanoTime();
		vanadium$acquireStartNs = startNs;
		if (VulkanDiagTracker.ENABLED) vanadium$t0 = startNs;
		vanadium$skipPresent = false;
		// Coalesce capture transitions on the render thread and reconfigure only if desired image count changes.
		boolean captureNow = CaptureOptimizationService.isCaptureActive();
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
		vanadium$drainAcquire();
	}

	@Inject(method = "acquireNextTexture", at = @At("RETURN"))
	private void vanadium$diagAcquireEnd(CallbackInfo ci) {
		long elapsed = System.nanoTime() - vanadium$acquireStartNs;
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
				List<CheckpointExtension.QueueCheckpoints> cps = device.checkpointExtension().retrieveCheckpoints(false);
				throw new IllegalStateException("Timeout acquiring swapchain image: " + VulkanUtils.formatCheckpoints(cps));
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
			// Deferred barriers belong to the frame's command buffer. The acquire wait then ends
			// that buffer, so the blit opens a new one in the submit stage that waits on the
			// swapchain image (vanilla records it after the wait too).
			bridge.vanadium$flushBarriers();
			vkEncoder.waitSemaphore(
				acquireSemaphores[currentAcquireSemaphore],
				0L,
				KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR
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
				KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFER_BIT_KHR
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
		if (VulkanDiagTracker.ENABLED) vanadium$t0 = System.nanoTime();
		if (vanadium$skipPresent) {
			VulkanAsyncPresenter.setDeepPipeline(false);
			vanadium$skipPresent = false;
			currentImageIndex = -1;
			VulkanNativeLowLatency.skipPresent();
			if (VulkanDiagTracker.ENABLED) VulkanDiagTracker.recordPresent(System.nanoTime() - vanadium$t0);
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

			// Keep one image acquired ahead, or two on uncapped throughput frames so the next
			// blit pops an image acquired a frame ago instead of waiting on this present.
			int desired = vanadium$deepAcquire() ? 2 : 1;
			int outstanding = VulkanAsyncPresenter.outstandingAcquires();
			AcquireSemaphorePool pool = vanadium$semaphores();
			int semIdx = outstanding < desired ? vanadium$reserveAcquireSemaphore(pool) : -1;
			VulkanAsyncPresenter.refreshArrivalRecording();
			VulkanAsyncPresenter.dispatch(device.vkDevice(), presentQueue, swapchain, presentSem, imgIdx,
				semIdx >= 0 ? acquireSemaphores[semIdx] : 0L, semIdx, VulkanNativeLowLatency.takePresentId());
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
			VulkanAsyncPresenter.setDeepPipeline(desired == 2 && outstanding == 2);
			if (VulkanDiagTracker.ENABLED) VulkanDiagTracker.recordPresent(System.nanoTime() - vanadium$t0);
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
		if (presentId == 0L) {
			return original.call(queue, info);
		}
		if (!VulkanNativeLowLatency.chainsPresentIds()) {
			VulkanNativeLowLatency.markPresent(presentId, true);
			return original.call(queue, info);
		}
		long prevPNext = info.pNext();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkPresentIdKHR ids = VkPresentIdKHR.calloc(stack)
				.sType$Default()
				.pNext(prevPNext)
				.swapchainCount(1)
				.pPresentIds(stack.longs(presentId));
			info.pNext(ids.address());
			VulkanNativeLowLatency.markPresent(presentId, true);
			int res = original.call(queue, info);
			VulkanNativeLowLatency.markPresent(presentId, false);
			return res;
		} finally {
			info.pNext(prevPNext);
		}
	}

	@Inject(method = "present", at = @At("RETURN"))
	private void vanadium$diagPresentEnd(CallbackInfo ci) {
		if (VulkanDiagTracker.ENABLED) VulkanDiagTracker.recordPresent(System.nanoTime() - vanadium$t0);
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
		return original.call(barrier, VulkanModernCapabilities.modernSyncActive()
			? KHRSynchronization2.VK_PIPELINE_STAGE_2_NONE_KHR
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
