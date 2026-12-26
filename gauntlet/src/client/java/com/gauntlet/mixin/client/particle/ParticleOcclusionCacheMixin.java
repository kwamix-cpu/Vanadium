package com.gauntlet.mixin.client.particle;

import com.gauntlet.render.culling.ParticleOcclusionCacheAccess;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Particle.class)
abstract class ParticleOcclusionCacheMixin implements ParticleOcclusionCacheAccess {
	@Unique private long gauntlet$occKey;
	@Unique private long gauntlet$occState;
	@Unique private long gauntlet$lightState;
	@Unique private int gauntlet$lightX;
	@Unique private int gauntlet$lightY;
	@Unique private int gauntlet$lightZ;
	@Unique private int gauntlet$lightValue;
	@Unique private short gauntlet$quadFlags;
	@Unique private Object gauntlet$constLayer;

	@Override
	public long gauntlet$occKey() {
		return this.gauntlet$occKey;
	}

	@Override
	public long gauntlet$occState() {
		return this.gauntlet$occState;
	}

	@Override
	public void gauntlet$setOccCache(long key, long state) {
		this.gauntlet$occKey = key;
		this.gauntlet$occState = state;
	}

	@Override
	public int gauntlet$cachedOcc(long epoch, long cellKey) {
		long st = this.gauntlet$occState;
		if ((st >>> 1) == epoch && this.gauntlet$occKey == cellKey) {
			return (int) (st & 1L);
		}
		return -1;
	}

	@Override
	public long gauntlet$lightState() {
		return this.gauntlet$lightState;
	}

	@Override
	public int gauntlet$lightX() {
		return this.gauntlet$lightX;
	}

	@Override
	public int gauntlet$lightY() {
		return this.gauntlet$lightY;
	}

	@Override
	public int gauntlet$lightZ() {
		return this.gauntlet$lightZ;
	}

	@Override
	public int gauntlet$lightValue() {
		return this.gauntlet$lightValue;
	}

	@Override
	public void gauntlet$setLightCache(long state, int x, int y, int z, int value) {
		this.gauntlet$lightState = state;
		this.gauntlet$lightX = x;
		this.gauntlet$lightY = y;
		this.gauntlet$lightZ = z;
		this.gauntlet$lightValue = value;
	}

	@Override
	public int gauntlet$cachedLight(long epoch, int bx, int by, int bz) {
		long st = this.gauntlet$lightState;
		if (st != 0L
				&& (st >>> 1) == epoch
				&& this.gauntlet$lightX == bx
				&& this.gauntlet$lightY == by
				&& this.gauntlet$lightZ == bz) {
			return this.gauntlet$lightValue;
		}
		return -1;
	}

	@Override
	public short gauntlet$quadFlags() {
		return this.gauntlet$quadFlags;
	}

	@Override
	public void gauntlet$setQuadFlags(short flags) {
		this.gauntlet$quadFlags = flags;
	}

	@Override
	public Object gauntlet$constLayer() {
		return this.gauntlet$constLayer;
	}

	@Override
	public void gauntlet$setConstLayer(Object layer) {
		this.gauntlet$constLayer = layer;
	}
}
