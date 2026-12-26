package com.gauntlet.visuals;

/** Access bridge for smooth sub-tick underwater vision interpolation on {@code LocalPlayer}. */
public interface SmoothWaterVisionAccess {
	float gauntlet$smoothWaterVision(float partialTick);
}
