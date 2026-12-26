package com.vanadium.mixin.client.particle;

import com.vanadium.render.culling.ParticleOcclusionCacheAccess;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Particle.class)
abstract class ParticleOcclusionCacheMixin implements ParticleOcclusionCacheAccess {
	@Unique private long vanadium$occKey;
	@Unique private long vanadium$occState;
	@Unique private long vanadium$lightState;
	@Unique private int vanadium$lightX;
	@Unique private int vanadium$lightY;
	@Unique private int vanadium$lightZ;
	@Unique private int vanadium$lightValue;
	@Unique private short vanadium$quadFlags;
	@Unique private Object vanadium$constLayer;

	@Override
	public long vanadium$occKey() {
		return this.vanadium$occKey;
	}

	@Override
	public long vanadium$occState() {
		return this.vanadium$occState;
	}

	@Override
	public void vanadium$setOccCache(long key, long state) {
		this.vanadium$occKey = key;
		this.vanadium$occState = state;
	}

	@Override
	public int vanadium$cachedOcc(long epoch, long cellKey) {
		long st = this.vanadium$occState;
		if ((st >>> 1) == epoch && this.vanadium$occKey == cellKey) {
			return (int) (st & 1L);
		}
		return -1;
	}

	@Override
	public long vanadium$lightState() {
		return this.vanadium$lightState;
	}

	@Override
	public int vanadium$lightX() {
		return this.vanadium$lightX;
	}

	@Override
	public int vanadium$lightY() {
		return this.vanadium$lightY;
	}

	@Override
	public int vanadium$lightZ() {
		return this.vanadium$lightZ;
	}

	@Override
	public int vanadium$lightValue() {
		return this.vanadium$lightValue;
	}

	@Override
	public void vanadium$setLightCache(long state, int x, int y, int z, int value) {
		this.vanadium$lightState = state;
		this.vanadium$lightX = x;
		this.vanadium$lightY = y;
		this.vanadium$lightZ = z;
		this.vanadium$lightValue = value;
	}

	@Override
	public int vanadium$cachedLight(long epoch, int bx, int by, int bz) {
		long st = this.vanadium$lightState;
		if (st != 0L
				&& (st >>> 1) == epoch
				&& this.vanadium$lightX == bx
				&& this.vanadium$lightY == by
				&& this.vanadium$lightZ == bz) {
			return this.vanadium$lightValue;
		}
		return -1;
	}

	@Override
	public short vanadium$quadFlags() {
		return this.vanadium$quadFlags;
	}

	@Override
	public void vanadium$setQuadFlags(short flags) {
		this.vanadium$quadFlags = flags;
	}

	@Override
	public Object vanadium$constLayer() {
		return this.vanadium$constLayer;
	}

	@Override
	public void vanadium$setConstLayer(Object layer) {
		this.vanadium$constLayer = layer;
	}
}
