package com.gauntlet.mixin.common;

import com.gauntlet.engine.ShapeHashCache;
import com.gauntlet.engine.SupportCache;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Caches the canonical interning hash on immutable shapes so repeated
 * {@code StateInterning.shape()} probes during block-state cache bootstrap stop re-running the
 * allocating {@code toAabbs()}-based hash on every probe and collision check. Shapes are
 * immutable after construction, so the cache never goes stale.
 */
@Mixin(VoxelShape.class)
abstract class VoxelShapeHashMixin implements ShapeHashCache, SupportCache {
	@Unique
	private int gauntlet$shapeHash;

	@Override
	public int gauntlet$cachedShapeHash() {
		return gauntlet$shapeHash;
	}

	@Override
	public void gauntlet$setCachedShapeHash(int hash) {
		gauntlet$shapeHash = hash;
	}

	@Unique
	private long gauntlet$supports;

	@Override
	public long gauntlet$supports() {
		return gauntlet$supports;
	}

	@Override
	public void gauntlet$setSupports(long supports) {
		gauntlet$supports = supports;
	}
}
