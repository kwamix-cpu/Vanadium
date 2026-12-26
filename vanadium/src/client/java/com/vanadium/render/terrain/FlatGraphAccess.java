package com.vanadium.render.terrain;

import org.jspecify.annotations.Nullable;

/** Optional render-thread view. A negative epoch means the vanilla graph is in use. */
public interface FlatGraphAccess {
	@Nullable FlatSectionGraph vanadium$flatGraph();

	default long vanadium$expectedChunksEpoch() {
		return vanadium$flatGraph() == null ? -1L : TerrainTopology.expectedChunksEpoch();
	}
}
