package com.vanadium.visuals;

/** Access bridge for smooth sub-tick underwater vision interpolation on {@code LocalPlayer}. */
public interface SmoothWaterVisionAccess {
	float vanadium$smoothWaterVision(float partialTick);
}
