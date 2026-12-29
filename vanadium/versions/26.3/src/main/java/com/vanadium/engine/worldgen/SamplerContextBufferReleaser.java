package com.vanadium.engine.worldgen;

import com.vanadium.mixin.common.worldgen.SamplerContextCacheCellAccessor;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;

/**
 * Releases {@code ScopedDensityBuffer} instances retained in {@code SamplerContext.cacheCells} back
 * to their {@code DensityBufferArena} when the owning {@code NoiseChunk} closes.
 */
public interface SamplerContextBufferReleaser {
	void vanadium$releaseCachedBuffers();

	/**
	 * Closes every cached buffer in {@code cells} back into its pool and clears the cell so a second
	 * release (or a later resample) never sees the recycled buffer. Cells that are null or not woven
	 * with {@link SamplerContextCacheCellAccessor} are skipped.
	 */
	static void releaseCells(Object[] cells) {
		if (cells == null) {
			return;
		}
		for (int i = 0; i < cells.length; i++) {
			if (cells[i] instanceof SamplerContextCacheCellAccessor acc) {
				ScopedDensityBuffer buf = acc.vanadium$getBuffer();
				if (buf != null) {
					acc.vanadium$setBuffer(null);
					acc.vanadium$setVolume(null);
					buf.close();
				}
			}
		}
	}
}
