package com.vanadium.core.tuning;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class SpeedTrialTest {
	private final Set<String> off = new HashSet<>();
	private final Random random = new Random(7);
	private long now = 1;

	/** Runs to the end; {@code cost} gives the frame time in ns for the switches that are off. */
	private SpeedTrial run(List<String> keys, ToDoubleFunction<Set<String>> cost) {
		SpeedTrial trial = new SpeedTrial(keys, (key, on) -> assertTrue(on ? off.remove(key) : off.add(key), key));
		while (trial.frame(now)) now += (long) (cost.applyAsDouble(off) * (1 + 0.02 * random.nextGaussian()));
		return trial;
	}

	@Test
	void turnsOffOnlyWhatCostsFrames() {
		SpeedTrial trial = run(List.of("helps", "costs", "nothing", "costsToo"),
			off -> 400_000 + (off.contains("helps") ? 60_000 : 0) - (off.contains("costs") ? 40_000 : 0) - (off.contains("costsToo") ? 20_000 : 0));
		assertEquals(List.of("costs", "costsToo"), trial.found());
		assertEquals(Set.of("costs", "costsToo"), off);
		SpeedTrial.Result last = trial.results().getLast();
		assertEquals(SpeedTrial.Stage.FINAL, last.stage());
		assertEquals(400.0 / 340 - 1, last.gain(), 0.02);
		assertEquals(1, trial.progress());
	}

	@Test
	void leavesEverythingOnWhenNothingCosts() {
		SpeedTrial trial = run(List.of("a", "b", "c"), off -> 400_000 + 5_000 * off.size());
		assertEquals(List.of(), trial.found());
		assertEquals(Set.of(), off);
	}

	@Test
	void putsBackSwitchesThatOnlyHelpAlone() {
		SpeedTrial trial = run(List.of("a", "b"), off -> now > 9_000_000_000L ? 400_000 : 400_000 - 20_000 * off.size());
		assertEquals(List.of(), trial.found());
		assertEquals(Set.of(), off);
	}

	@Test
	void cancellingTurnsEverythingBackOn() {
		for (int frames = 500; frames < 60_000; frames += 1_700) {
			SpeedTrial trial = new SpeedTrial(List.of("a", "b"), (key, on) -> assertTrue(on ? off.remove(key) : off.add(key), key));
			for (int i = 0; i < frames && trial.frame(now); i++) now += 400_000 - 30_000L * off.size();
			if (trial.progress() == 1) break;
			trial.cancel();
			assertEquals(Set.of(), off, "after " + frames);
			assertFalse(trial.frame(now));
		}
	}

	@Test
	void slowFramesStillFillEveryTurn() {
		SpeedTrial trial = run(List.of("a"), off -> off.isEmpty() ? 60_000_000 : 40_000_000);
		assertEquals(List.of("a"), trial.found());
	}
}
