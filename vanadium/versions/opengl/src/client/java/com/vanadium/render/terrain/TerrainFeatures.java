package com.vanadium.render.terrain;

import com.vanadium.VanadiumCommon;

public final class TerrainFeatures {
	private TerrainFeatures() {}

	public static boolean fastTranslucentSort() {
		var config = VanadiumCommon.config();
		return config.terrainEngineEnabled && config.terrainFastTranslucentSort;
	}
}
