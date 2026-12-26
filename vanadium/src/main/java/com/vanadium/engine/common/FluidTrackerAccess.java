package com.vanadium.engine.common;

/**
 * Direct accessor interface mixed into {@code EntityFluidInteraction$Tracker} so
 * {@code EntityFluidInteractionFastMixin} can update {@code height} and {@code eyesInside}
 * without reflection or extra wrapper allocations.
 */
public interface FluidTrackerAccess {
	double vanadium$height();

	void vanadium$setHeight(double height);

	void vanadium$setEyesInside(boolean eyesInside);

	void vanadium$reset();
}
