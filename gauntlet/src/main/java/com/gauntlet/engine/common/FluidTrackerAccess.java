package com.gauntlet.engine.common;

/**
 * Direct accessor interface mixed into {@code EntityFluidInteraction$Tracker} so
 * {@code EntityFluidInteractionFastMixin} can update {@code height} and {@code eyesInside}
 * without reflection or extra wrapper allocations.
 */
public interface FluidTrackerAccess {
	double gauntlet$height();

	void gauntlet$setHeight(double height);

	void gauntlet$setEyesInside(boolean eyesInside);

	void gauntlet$reset();
}
