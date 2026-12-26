package com.gauntlet.core.pacing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.IntToDoubleFunction;
import org.junit.jupiter.api.Test;

class FrameConductorTest {
	private final FrameConductor conductor = new FrameConductor();
	private long now = 1;
	private int changes;

	/** Plays a scene whose frame time depends on the stage. */
	private void play(double seconds, IntToDoubleFunction millis) {
		long end = now + (long) (seconds * 1e9);
		while (now < end) {
			int stage = conductor.stage();
			now += (long) (millis.applyAsDouble(stage) * 1e6);
			conductor.frame(now, 60);
			if (conductor.stage() != stage) changes++;
		}
	}

	@Test
	void leavesAFastGameAlone() {
		play(30, stage -> 16.7);
		assertEquals(0, conductor.stage());
		assertEquals(0, changes);
	}

	@Test
	void climbsOnlyAsFarAsNeeded() {
		play(20, stage -> stage >= 2 ? 16.5 : 24 - 3 * stage);
		assertEquals(2, conductor.stage());
	}

	@Test
	void givesDetailBackWhenTheFightIsOver() {
		play(12, stage -> 30 - 4 * stage);
		assertEquals(FrameConductor.LAST, conductor.stage());
		play(20, stage -> 8);
		assertEquals(0, conductor.stage());
	}

	@Test
	void undoesAStageThatDoesNotHelp() {
		play(20, stage -> 25);
		assertEquals(0, conductor.stage());
		assertEquals(2, changes, "one attempt, taken back, then left alone");
		play(280, stage -> 25);
		assertTrue(changes <= 8, "attempts have to get rarer, not " + changes / 2 + " in five minutes");
	}

	@Test
	void waitsForTheWorldToLoad() {
		play(5, stage -> 40);
		assertEquals(0, changes);
	}

	@Test
	void doesNotFlickerBetweenTwoStages() {
		play(300, stage -> stage >= 1 ? 16.5 : 20);
		assertTrue(changes <= 16, "changed " + changes + " times in five minutes");
	}

	@Test
	void ignoresPauses() {
		for (int i = 0; i < 100; i++) {
			now += 1_000_000_000L;
			conductor.frame(now, 60);
		}
		assertEquals(0, conductor.stage());
	}

	@Test
	void resetShowsEverything() {
		play(12, stage -> 30 - 4 * stage);
		conductor.reset();
		assertEquals(0, conductor.stage());
		assertEquals(Integer.MAX_VALUE, conductor.limits().mobs());
	}
}
