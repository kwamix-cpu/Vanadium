package com.gauntlet.render.culling;

public interface EntityVisibilityCache {
	boolean gauntlet$excluded(long epoch);
	EntitySweepMemo gauntlet$sweepMemo();
}
