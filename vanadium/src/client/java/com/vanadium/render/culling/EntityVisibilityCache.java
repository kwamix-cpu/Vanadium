package com.vanadium.render.culling;

public interface EntityVisibilityCache {
	boolean vanadium$excluded(long epoch);
	EntitySweepMemo vanadium$sweepMemo();
}
