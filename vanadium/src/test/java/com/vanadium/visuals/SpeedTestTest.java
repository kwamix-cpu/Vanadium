package com.vanadium.visuals;

import com.vanadium.core.config.VanadiumConfig;
import com.vanadium.ui.VanadiumSettingsScreen.RestartGate;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SpeedTestTest {
	@Test
	void triesOnlySwitchesThatWorkAtOnce() {
		VanadiumConfig config = new VanadiumConfig();
		config.setupGoal = "MAX_FPS";
		List<String> all = SpeedTest.candidates(config, 500);
		assertEquals(Stream.of(SpeedTest.ALWAYS, SpeedTest.CROWDS, SpeedTest.LOOKS).flatMap(List::stream).toList(), all, "all are on by default");
		all.forEach(key -> assertFalse(RestartGate.requiresRestart(key), key));
	}

	@Test
	void judgesCrowdFeaturesOnlyInACrowdAndLooksOnlyForMaxFps() {
		VanadiumConfig config = new VanadiumConfig();
		config.guiFastLtrText = false;
		List<String> some = SpeedTest.candidates(config, 3);
		assertFalse(some.contains("guiFastLtrText"), "already off");
		assertTrue(some.stream().noneMatch(SpeedTest.CROWDS::contains));
		assertTrue(some.stream().noneMatch(SpeedTest.LOOKS::contains));
	}
}
