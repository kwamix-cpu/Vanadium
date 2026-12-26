package com.gauntlet.render.culling;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies the Wave 21 single-call {@link ParticleOcclusionCacheAccess#gauntlet$cachedLight}
 * contract (including uninitialized {@code epoch == 0} safety, cell boundary invalidation, and
 * loaded/unloaded cached light reuse).
 */
final class Wave21ParticleCacheTest {
	@Test
	void uninitializedCacheNeverMatchesEvenZeroEpochAtOrigin() {
		StubCache cache = new StubCache();
		assertEquals(-1, cache.gauntlet$cachedLight(0L, 0, 0, 0));
		assertEquals(-1, cache.gauntlet$cachedLight(1L, 0, 0, 0));
	}

	@Test
	void singleCallCachedLightHitsOnlyForExactEpochAndCell() {
		StubCache cache = new StubCache();
		long epoch = 42L;
		cache.gauntlet$setLightCache((epoch << 1) | 1L, -5, 70, 12, 0x00F00080);

		assertEquals(0x00F00080, cache.gauntlet$cachedLight(epoch, -5, 70, 12));
		assertEquals(-1, cache.gauntlet$cachedLight(epoch + 1, -5, 70, 12));
		assertEquals(-1, cache.gauntlet$cachedLight(epoch, -4, 70, 12));
		assertEquals(-1, cache.gauntlet$cachedLight(epoch, -5, 71, 12));
		assertEquals(-1, cache.gauntlet$cachedLight(epoch, -5, 70, 13));

		// Unloaded cached cell (low bit 0, value 0) still returns 0 (non-negative hit).
		cache.gauntlet$setLightCache(epoch << 1, 3, 64, 9, 0);
		assertEquals(0, cache.gauntlet$cachedLight(epoch, 3, 64, 9));
	}

	@Test
	void singleCallCachedOccHitsOnlyForExactEpochAndCell() {
		StubCache cache = new StubCache();
		long epoch = 17L;
		long key = com.gauntlet.core.culling.ParticleCellOcclusion.packCellKey(12, 65, -8);
		assertEquals(-1, cache.gauntlet$cachedOcc(epoch, key));

		cache.gauntlet$setOccCache(key, (epoch << 1) | 1L);
		assertEquals(1, cache.gauntlet$cachedOcc(epoch, key));
		assertEquals(-1, cache.gauntlet$cachedOcc(epoch + 1L, key));
		assertEquals(-1, cache.gauntlet$cachedOcc(epoch, key + 1L));

		cache.gauntlet$setOccCache(key, epoch << 1);
		assertEquals(0, cache.gauntlet$cachedOcc(epoch, key));
	}

	@Test
	void intersectsPlanesHandlesBoundariesNegZeroAndNan() {
		// Axis-aligned unit cube frustum [-10, 10]^3 around origin: each plane is (nx, ny, nz, w, |nx|+|ny|+|nz|)
		float[] planes = new float[] {
			 1f,  0f,  0f, 10f, 1f,
			-1f,  0f,  0f, 10f, 1f,
			 0f,  1f,  0f, 10f, 1f,
			 0f, -1f,  0f, 10f, 1f,
			 0f,  0f,  1f, 10f, 1f,
			 0f,  0f, -1f, 10f, 1f
		};
		assertEquals(true, ParticleCullingManager.intersectsPlanes(planes, 0f, 0f, 0f, 0.5f));
		assertEquals(true, ParticleCullingManager.intersectsPlanes(planes, 10.5f, 0f, 0f, 0.5f));
		assertEquals(false, ParticleCullingManager.intersectsPlanes(planes, 10.51f, 0f, 0f, 0.5f));
		assertEquals(false, ParticleCullingManager.intersectsPlanes(planes, 0f, 0f, -11.0f, 0.5f));
		// -0.0f distance must still count as >= 0f (inside), while NaN must reject.
		float[] negZeroPlanes = planes.clone();
		negZeroPlanes[3] = -0.0f;
		assertEquals(true, ParticleCullingManager.intersectsPlanes(negZeroPlanes, 0f, 0f, 0f, 0f));
		float[] nanPlanes = planes.clone();
		nanPlanes[18] = Float.NaN;
		assertEquals(false, ParticleCullingManager.intersectsPlanes(nanPlanes, 0f, 0f, 0f, 0.5f));
	}

	private static final class StubCache implements ParticleOcclusionCacheAccess {
		private long occKey, occState;
		private long lightState;
		private int lightX, lightY, lightZ, lightValue;

		@Override public long gauntlet$occKey() { return occKey; }
		@Override public long gauntlet$occState() { return occState; }
		@Override public void gauntlet$setOccCache(long key, long state) {
			this.occKey = key;
			this.occState = state;
		}
		@Override public long gauntlet$lightState() { return lightState; }
		@Override public int gauntlet$lightX() { return lightX; }
		@Override public int gauntlet$lightY() { return lightY; }
		@Override public int gauntlet$lightZ() { return lightZ; }
		@Override public int gauntlet$lightValue() { return lightValue; }
		@Override public void gauntlet$setLightCache(long state, int x, int y, int z, int value) {
			this.lightState = state;
			this.lightX = x;
			this.lightY = y;
			this.lightZ = z;
			this.lightValue = value;
		}
	}
}
