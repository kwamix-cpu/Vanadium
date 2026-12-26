package com.gauntlet.engine.worldgen;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;

/** Accessor bridge into {@link net.minecraft.world.level.levelgen.blending.BlendingData}. */
public interface BlendingDataFastAccess {
	LevelHeightAccessor gauntlet$areaWithOldGeneration();

	List<List<Holder<Biome>>> gauntlet$biomes();

	int gauntlet$cellX(int index);

	int gauntlet$cellZ(int index);

	double gauntlet$getDensity(int cellX, int cellY, int cellZ);

	void gauntlet$accumulateDensities(int baseQX, int baseQZ, int minCellY, int maxCellY, BlenderDensityAccumulator acc);
}
