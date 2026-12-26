package com.gauntlet.visuals;

/**
 * Bridge between {@code GameRendererSmoothLightmapMixin} and {@code LightmapExtractorSmoothingMixin}
 * for high-refresh-rate lightmap interpolation.
 */
public interface SmoothLightmapAccess {
	void gauntlet$prepareSmoothExtract(float partialTick);
}
