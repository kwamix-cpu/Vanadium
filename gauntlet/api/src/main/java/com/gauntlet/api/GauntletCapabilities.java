package com.gauntlet.api;

/**
 * Declares which optimization and visual subsystems are currently active in Gauntlet.
 * Aurora Client reads this so it can yield overlapping hooks and share Gauntlet's
 * visibility, occlusion, shader, and frame-pacing services cleanly.
 */
public record GauntletCapabilities(
	boolean terrainEngineActive,
	boolean entityOcclusionActive,
	boolean blockEntityOcclusionActive,
	boolean guiOptimizationsActive,
	boolean textOptimizationsActive,
	boolean particleOptimizationsActive,
	boolean backendDispatchCacheActive,
	boolean lightingEngineActive,
	boolean smoothFogActive,
	boolean gradientDitherActive,
	boolean dynamicLightsActive,
	String graphicsBackend
) {}
