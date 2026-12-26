package com.gauntlet.render.terrain;

/**
 * Callback implemented by {@code SectionUpdateTracker} to keep its L1-resident dirty bitset and
 * dirty counter synchronized with {@code SectionDirtyState} mutations.
 */
public interface SectionDirtyBitSink {
	void gauntlet$setSlotDirty(int slot, boolean dirty);
}
