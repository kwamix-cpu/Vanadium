package com.gauntlet.render.backend;

import com.gauntlet.core.config.GauntletConfig;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import org.lwjgl.vulkan.VkCommandBuffer;

/**
 * Duck bridge mixed into {@code VulkanCommandEncoder} so Gauntlet's modern Vulkan synchronization
 * and {@code VK_EXT_mesh_shader} terrain engine can record compute dispatches and narrow barriers
 * into the active command buffer cleanly.
 */
public interface VulkanEncoderBridge {
	VulkanDevice gauntlet$device();

	VkCommandBuffer gauntlet$commandBuffer();

	/** Flushes any deferred transfer or graphics barriers on the current command buffer. */
	void gauntlet$flushBarriers();

	/** Marks that a transfer write occurred on the current command buffer (deferred barrier). */
	void gauntlet$markTransferWrite();

	/**
	 * Records a buffer transfer write that reads only fresh staging memory. Call before recording
	 * the copy: a range that overlaps a pending transfer or a tracked graphics read is synchronized
	 * first, and unlike {@link #gauntlet$markTransferWrite()} later disjoint transfers keep coalescing.
	 */
	default void gauntlet$recordBufferTransferWrite(long buffer, long offset, long length) {
		gauntlet$markTransferWrite();
	}

	/** Records a graphics-stage buffer read so disjoint buffer transfers can skip premature graphics barriers. */
	void gauntlet$recordGraphicsBufferRead(long bufferHandle, long offset, long length);

	/** Marks an untracked graphics read (raw command buffer or fallback descriptor path), failing closed. */
	void gauntlet$markUntrackedGraphicsRead();

	/** Emits a narrow barrier from compute shader SSBO/indirect writes to mesh shader + draw indirect reads. */
	void gauntlet$barrierComputeToMeshDraw();

	/**
	 * Writes the end-of-frame hardware GPU timestamp into {@code cmd} right before the swapchain
	 * blit command buffer closes, capturing full-frame GPU execution including the blit.
	 */
	void gauntlet$writeFrameEndTimestamp(VkCommandBuffer cmd);

	/**
	 * Performs pre-input Vulkan low-latency synchronization (Reflex JIT delay or Ultra 1-frame sync)
	 * before fresh input polling and frame extraction. Returns {@code true} if the render thread waited.
	 */
	boolean gauntlet$awaitPreFrameLowLatency(GauntletConfig.VulkanLowLatencyMode mode, boolean nextFrameIsTick);

	/** Queries or waits for {@code submitIndex} completion on the encoder's timeline semaphore. */
	boolean gauntlet$awaitSubmitCompletion(long submitIndex, long timeoutNs);

	/** Timeline value the commands recorded now will signal when submitted. */
	default long gauntlet$currentSubmitIndex() {
		return Long.MAX_VALUE;
	}

	/** Newest submit known to have completed, without asking the GPU. */
	default long gauntlet$completedSubmitIndex() {
		return Long.MIN_VALUE;
	}

	/** Newest completed submit after reading the timeline semaphore once. */
	default long gauntlet$pollCompletedSubmitIndex() {
		return gauntlet$completedSubmitIndex();
	}

	/** Submits the current {@code submit()} call keeps in flight, chosen once at its start. */
	default long gauntlet$submitWaitDepth() {
		return com.gauntlet.core.render.SubmitDepth.VANILLA;
	}
}
