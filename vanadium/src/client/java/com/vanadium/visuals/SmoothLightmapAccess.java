package com.vanadium.visuals;

/**
 * Bridge between {@code GameRendererSmoothLightmapMixin} and {@code LightmapExtractorSmoothingMixin}
 * for high-refresh-rate lightmap interpolation.
 */
public interface SmoothLightmapAccess {
	void vanadium$prepareSmoothExtract(float partialTick);
}
