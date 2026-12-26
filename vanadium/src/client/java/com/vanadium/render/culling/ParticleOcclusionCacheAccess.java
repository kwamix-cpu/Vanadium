package com.vanadium.render.culling;

/**
 * Per-particle cache of the last resolved {@link com.vanadium.core.culling.ParticleCellOcclusion}
 * proof (cell key + packed {@code (epoch << 1) | hidden}) and base {@code Particle.getLightCoords}
 * result (packed {@code (lightEpoch << 1) | loaded} + exact block cell + light value) so
 * particles skip table hashing and cache-line probes across inter-tick frames.
 */
public interface ParticleOcclusionCacheAccess {
	long vanadium$occKey();

	long vanadium$occState();

	void vanadium$setOccCache(long key, long state);

	/** Single-call occlusion cache lookup; returns {@code 1} occluded, {@code 0} visible, or {@code -1} on miss. */
	default int vanadium$cachedOcc(long epoch, long cellKey) {
		long st = vanadium$occState();
		if ((st >>> 1) == epoch && vanadium$occKey() == cellKey) {
			return (int) (st & 1L);
		}
		return -1;
	}

	long vanadium$lightState();

	int vanadium$lightX();

	int vanadium$lightY();

	int vanadium$lightZ();

	int vanadium$lightValue();

	void vanadium$setLightCache(long state, int x, int y, int z, int value);

	/** Single-call light cache lookup; returns the cached packed light or {@code -1} on miss. */
	default int vanadium$cachedLight(long epoch, int bx, int by, int bz) {
		long st = vanadium$lightState();
		if (st != 0L
				&& (st >>> 1) == epoch
				&& vanadium$lightX() == bx
				&& vanadium$lightY() == by
				&& vanadium$lightZ() == bz) {
			return vanadium$lightValue();
		}
		return -1;
	}

	/** Per-particle cached {@code ParticleCullingManager} quad flags ({@code < 0} when resolved). */
	default short vanadium$quadFlags() {
		return 0;
	}

	default void vanadium$setQuadFlags(short flags) {
	}

	/** Per-particle cached constant {@code SingleQuadParticle.Layer}, or {@code null} if dynamic/unset. */
	default Object vanadium$constLayer() {
		return null;
	}

	default void vanadium$setConstLayer(Object layer) {
	}
}
