package com.gauntlet.render.terrain;

import org.jspecify.annotations.Nullable;

/** Optional render-thread view. A negative epoch means the vanilla graph is in use. */
public interface FlatGraphAccess {
	@Nullable FlatSectionGraph gauntlet$flatGraph();

	default long gauntlet$expectedChunksEpoch() {
		return gauntlet$flatGraph() == null ? -1L : TerrainTopology.expectedChunksEpoch();
	}
}
