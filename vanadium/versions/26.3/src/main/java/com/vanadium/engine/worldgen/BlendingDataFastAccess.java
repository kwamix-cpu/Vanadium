package com.vanadium.engine.worldgen;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;

/**
 * Direct zero-allocation biome and density access on {@code BlendingData} for {@code Blender}.
 */
public interface BlendingDataFastAccess {
	LevelHeightAccessor vanadium$areaWithOldGeneration();

	List<List<Holder<Biome>>> vanadium$biomes();

	int vanadium$cellX(int index);

	int vanadium$cellZ(int index);

	float vanadium$getDensity(int cellX, int cellY, int cellZ);

	void vanadium$accumulateDensities(int baseQX, int baseQZ, int minCellY, int maxCellY, BlenderDensityAccumulator acc);
}
