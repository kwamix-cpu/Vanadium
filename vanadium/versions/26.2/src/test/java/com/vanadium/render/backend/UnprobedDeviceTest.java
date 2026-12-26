package com.vanadium.render.backend;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class UnprobedDeviceTest {
	/** Beside Polydium the probe never runs. A limit of one sent every terrain draw on its own. */
	@Test
	void terrainStillDrawsInBatchesWhenAnotherModCreatedTheDevice() {
		assertTrue(VulkanModernCapabilities.get().maxDrawIndirectCount() >= 65535);
	}
}
