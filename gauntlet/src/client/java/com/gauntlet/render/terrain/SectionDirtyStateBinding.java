package com.gauntlet.render.terrain;

/**
 * Implemented by {@code SectionUpdateTracker$SectionDirtyState} to bind each slot to its owning
 * {@link SectionDirtyBitSink} once when {@code SectionUpdateTracker} is constructed.
 */
public interface SectionDirtyStateBinding {
	void gauntlet$bindDirtySink(SectionDirtyBitSink sink, int slot);
}
