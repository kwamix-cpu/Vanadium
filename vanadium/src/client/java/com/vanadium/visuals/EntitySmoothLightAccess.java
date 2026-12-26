package com.vanadium.visuals;

/**
 * Per-entity temporal light smoothing access implemented via {@code EntitySmoothLightMixin}.
 * Stores primitive fields directly on {@code Entity} to avoid any map lookups or allocations.
 */
public interface EntitySmoothLightAccess {
	int vanadium$smoothLight(int targetPacked, long nowNs, double x, double y, double z, int levelId);
}
