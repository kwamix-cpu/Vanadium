package com.vanadium.mixin.common.worldgen;

import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(value = NoiseChunk.NoiseInterpolator.class, priority = 500)
abstract class NoiseSliceMixin {
	/**
	 * @author Vanadium
	 * @reason The rectangular allocation already constructs every zero-filled row.
	 */
	@Overwrite
	private double[][] allocateSlice(int height, int width) {
		return new double[width + 1][height + 1];
	}
}
