package com.vanadium.render.pacing;

import net.minecraft.client.OptionInstance;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class NativeFrameLimitTest {
	@Test
	void readsUnlimitedFromTheLastSliderStop() {
		assertEquals(260, NativeFrameLimit.lastStop(slider(26)));
		assertEquals(1500, NativeFrameLimit.lastStop(slider(150)));
	}

	private static OptionInstance.ValueSet<Integer> slider(int steps) {
		return new OptionInstance.IntRange(1, steps).xmap(value -> value * 10, value -> value / 10, true);
	}
}
