package com.gauntlet.render.backend;

import com.gauntlet.core.config.GauntletConfig;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;

import static org.junit.jupiter.api.Assertions.*;

final class VulkanSharedFenceTest {
	@Test
	void closeIsNoOpAndCompletionLatchesOnceSubmittedWorkRetires() {
		var done = new AtomicBoolean(false);
		var calls = new AtomicInteger();
		VulkanEncoderBridge stub = new VulkanEncoderBridge() {
			@Override public com.mojang.blaze3d.vulkan.VulkanDevice gauntlet$device() { return null; }
			@Override public VkCommandBuffer gauntlet$commandBuffer() { return null; }
			@Override public void gauntlet$flushBarriers() {}
			@Override public void gauntlet$markTransferWrite() {}
			@Override public void gauntlet$recordGraphicsBufferRead(long b, long o, long l) {}
			@Override public void gauntlet$markUntrackedGraphicsRead() {}
			@Override public void gauntlet$barrierComputeToMeshDraw() {}
			@Override public void gauntlet$writeFrameEndTimestamp(VkCommandBuffer cmd) {}
			@Override public boolean gauntlet$awaitPreFrameLowLatency(GauntletConfig.VulkanLowLatencyMode m, boolean t) { return false; }
			@Override public boolean gauntlet$awaitSubmitCompletion(long submitIndex, long timeoutNs) {
				assertEquals(42L, submitIndex);
				calls.incrementAndGet();
				return done.get();
			}
		};

		var fence = new VulkanSharedFence(stub, 42L);
		assertFalse(fence.awaitCompletion(0L));
		assertEquals(1, calls.get());
		// Closing one caller's handle must not falsely report complete to another caller.
		fence.close();
		assertFalse(fence.awaitCompletion(0L));
		assertEquals(2, calls.get());
		// Once the GPU retires submit 42, completion latches without further encoder queries.
		done.set(true);
		assertTrue(fence.awaitCompletion(0L));
		assertEquals(3, calls.get());
		assertTrue(fence.awaitCompletion(0L));
		assertEquals(3, calls.get());
	}
}
