package com.vanadium.render.backend;

import com.vanadium.core.config.VanadiumConfig;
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
			@Override public com.mojang.blaze3d.vulkan.VulkanDevice vanadium$device() { return null; }
			@Override public VkCommandBuffer vanadium$commandBuffer() { return null; }
			@Override public void vanadium$flushBarriers() {}
			@Override public void vanadium$markTransferWrite() {}
			@Override public void vanadium$recordGraphicsBufferRead(long b, long o, long l) {}
			@Override public void vanadium$markUntrackedGraphicsRead() {}
			@Override public void vanadium$barrierComputeToMeshDraw() {}
			@Override public void vanadium$writeFrameEndTimestamp(VkCommandBuffer cmd) {}
			@Override public boolean vanadium$awaitPreFrameLowLatency(VanadiumConfig.VulkanLowLatencyMode m, boolean t) { return false; }
			@Override public boolean vanadium$awaitSubmitCompletion(long submitIndex, long timeoutNs) {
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
