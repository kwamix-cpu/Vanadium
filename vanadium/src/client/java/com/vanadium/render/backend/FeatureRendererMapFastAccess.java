package com.vanadium.render.backend;

import net.minecraft.client.renderer.feature.FeatureRenderer;

/**
 * Duck access mixed into {@code FeatureRendererMap} exposing compact filtered views of only the
 * registered renderers that actually override {@code beginPrepare} or {@code finishPrepare}.
 */
public interface FeatureRendererMapFastAccess {
	Iterable<FeatureRenderer<?>> vanadium$beginPrepareValues();

	Iterable<FeatureRenderer<?>> vanadium$finishPrepareValues();
}
