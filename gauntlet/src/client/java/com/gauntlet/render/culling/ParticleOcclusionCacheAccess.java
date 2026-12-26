package com.gauntlet.render.culling;

/**
 * Per-particle cache of the last resolved {@link com.gauntlet.core.culling.ParticleCellOcclusion}
 * proof (cell key + packed {@code (epoch << 1) | hidden}) and base {@code Particle.getLightCoords}
 * result (packed {@code (lightEpoch << 1) | loaded} + exact block cell + light value) so
 * particles skip table hashing and cache-line probes across inter-tick frames.
 */
public interface ParticleOcclusionCacheAccess {
	long gauntlet$occKey();

	long gauntlet$occState();

	void gauntlet$setOccCache(long key, long state);

	/** Single-call occlusion cache lookup; returns {@code 1} occluded, {@code 0} visible, or {@code -1} on miss. */
	default int gauntlet$cachedOcc(long epoch, long cellKey) {
		long st = gauntlet$occState();
		if ((st >>> 1) == epoch && gauntlet$occKey() == cellKey) {
			return (int) (st & 1L);
		}
		return -1;
	}

	long gauntlet$lightState();

	int gauntlet$lightX();

	int gauntlet$lightY();

	int gauntlet$lightZ();

	int gauntlet$lightValue();

	void gauntlet$setLightCache(long state, int x, int y, int z, int value);

	/** Single-call light cache lookup; returns the cached packed light or {@code -1} on miss. */
	default int gauntlet$cachedLight(long epoch, int bx, int by, int bz) {
		long st = gauntlet$lightState();
		if (st != 0L
				&& (st >>> 1) == epoch
				&& gauntlet$lightX() == bx
				&& gauntlet$lightY() == by
				&& gauntlet$lightZ() == bz) {
			return gauntlet$lightValue();
		}
		return -1;
	}

	/** Per-particle cached {@code ParticleCullingManager} quad flags ({@code < 0} when resolved). */
	default short gauntlet$quadFlags() {
		return 0;
	}

	default void gauntlet$setQuadFlags(short flags) {
	}

	/** Per-particle cached constant {@code SingleQuadParticle.Layer}, or {@code null} if dynamic/unset. */
	default Object gauntlet$constLayer() {
		return null;
	}

	default void gauntlet$setConstLayer(Object layer) {
	}
}
