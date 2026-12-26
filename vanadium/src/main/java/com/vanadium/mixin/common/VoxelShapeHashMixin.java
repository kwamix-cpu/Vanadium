package com.vanadium.mixin.common;

import com.vanadium.engine.ShapeHashCache;
import com.vanadium.engine.SupportCache;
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
	private int vanadium$shapeHash;

	@Override
	public int vanadium$cachedShapeHash() {
		return vanadium$shapeHash;
	}

	@Override
	public void vanadium$setCachedShapeHash(int hash) {
		vanadium$shapeHash = hash;
	}

	@Unique
	private long vanadium$supports;

	@Override
	public long vanadium$supports() {
		return vanadium$supports;
	}

	@Override
	public void vanadium$setSupports(long supports) {
		vanadium$supports = supports;
	}
}
