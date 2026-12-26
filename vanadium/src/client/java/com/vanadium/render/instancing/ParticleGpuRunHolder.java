package com.vanadium.render.instancing;

import net.minecraft.client.particle.SingleQuadParticle;
import org.jspecify.annotations.Nullable;

/**
 * Implemented by {@code QuadParticleRenderState}: this frame's GPU runs per layer, next to the
 * layer storage that holds the CPU particles.
 */
public interface ParticleGpuRunHolder {
	/** The run of {@code layer} for the current frame, or {@code null}. */
	ParticleGpuFrame.@Nullable Run vanadium$gpuRun(SingleQuadParticle.Layer layer);

	void vanadium$addGpuRun(ParticleGpuFrame.Run run);

	boolean vanadium$hasGpuRuns();

	/**
	 * Makes sure {@code layer} has a storage, as vanilla's first {@code add} would, so
	 * {@code layers()} reports a layer whose particles are all on the GPU.
	 */
	void vanadium$ensureLayer(SingleQuadParticle.Layer layer);
}
