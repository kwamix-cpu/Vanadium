package com.gauntlet.mixin.client.particle;

import com.gauntlet.mixin.client.fastwrite.QuadParticleStorageAccess;
import com.gauntlet.render.culling.QuadParticleStateDirectAccess;
import com.gauntlet.render.instancing.ParticleGpuFrame;
import com.gauntlet.render.instancing.ParticleGpuRunHolder;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Eliminates repeated {@code Map.computeIfAbsent(layer, lambda)} lookups inside
 * {@link QuadParticleRenderState#add} using a 3-slot inline MRU cache (covering all three vanilla
 * particle layers — {@code TERRAIN}, {@code OPAQUE}, {@code TRANSLUCENT} — without thrashing when
 * particle layers interleave) and exposes direct storage lookup + batched count updates for
 * {@link com.gauntlet.render.culling.ParticleCullingManager}. Also holds this frame's GPU-instanced
 * particle runs per layer ({@link ParticleGpuRunHolder}).
 */
@Mixin(QuadParticleRenderState.class)
abstract class QuadParticleRenderStateLayerCacheMixin implements QuadParticleStateDirectAccess, ParticleGpuRunHolder {
	@Shadow @Final private Map<SingleQuadParticle.Layer, ?> particles;
	@Shadow private int particleCount;

	@Unique private SingleQuadParticle.Layer gauntlet$layer0;
	@Unique private Object gauntlet$storage0;
	@Unique private SingleQuadParticle.Layer gauntlet$layer1;
	@Unique private Object gauntlet$storage1;
	@Unique private SingleQuadParticle.Layer gauntlet$layer2;
	@Unique private Object gauntlet$storage2;
	@Unique private ParticleGpuFrame.Run[] gauntlet$gpuRuns = new ParticleGpuFrame.Run[4];
	@Unique private int gauntlet$gpuRunCount;
	@Unique private long gauntlet$gpuRunFrame = -1L;

	@Override
	public @Nullable Object gauntlet$storageForLayer(SingleQuadParticle.Layer layer) {
		if (layer == gauntlet$layer0) {
			return gauntlet$storage0;
		}
		if (layer == gauntlet$layer1) {
			return gauntlet$storage1;
		}
		if (layer == gauntlet$layer2) {
			return gauntlet$storage2;
		}
		Object storage = this.particles.get(layer);
		if (storage != null) {
			gauntlet$layer2 = gauntlet$layer1;
			gauntlet$storage2 = gauntlet$storage1;
			gauntlet$layer1 = gauntlet$layer0;
			gauntlet$storage1 = gauntlet$storage0;
			gauntlet$layer0 = layer;
			gauntlet$storage0 = storage;
		}
		return storage;
	}

	@Override
	public void gauntlet$addParticleCount(int delta) {
		this.particleCount += delta;
	}

	@Override
	public ParticleGpuFrame.@Nullable Run gauntlet$gpuRun(SingleQuadParticle.Layer layer) {
		if (gauntlet$gpuRunFrame != ParticleGpuFrame.frame()) {
			return null;
		}
		for (int i = 0; i < gauntlet$gpuRunCount; i++) {
			ParticleGpuFrame.Run run = gauntlet$gpuRuns[i];
			if (run.layer == layer) {
				return run;
			}
		}
		return null;
	}

	@Override
	public void gauntlet$addGpuRun(ParticleGpuFrame.Run run) {
		long frame = ParticleGpuFrame.frame();
		if (gauntlet$gpuRunFrame != frame) {
			gauntlet$gpuRunFrame = frame;
			gauntlet$gpuRunCount = 0;
		}
		if (gauntlet$gpuRunCount == gauntlet$gpuRuns.length) {
			gauntlet$gpuRuns = Arrays.copyOf(gauntlet$gpuRuns, gauntlet$gpuRunCount * 2);
		}
		gauntlet$gpuRuns[gauntlet$gpuRunCount++] = run;
	}

	@Override
	public boolean gauntlet$hasGpuRuns() {
		return gauntlet$gpuRunFrame == ParticleGpuFrame.frame() && gauntlet$gpuRunCount > 0;
	}

	@Override
	public void gauntlet$ensureLayer(SingleQuadParticle.Layer layer) {
		if (this.particles.get(layer) != null) {
			return;
		}
		// Creates the storage through vanilla's own computeIfAbsent, then drops the placeholder quad.
		((QuadParticleRenderState) (Object) this).add(layer, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0, 0);
		if (this.particles.get(layer) instanceof QuadParticleStorageAccess storage) {
			storage.gauntlet$setCount(storage.gauntlet$count() - 1);
		}
		this.particleCount--;
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	@Redirect(
		method = "add",
		at = @At(
			value = "INVOKE",
			target = "Ljava/util/Map;computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;"
		),
		require = 1
	)
	private Object gauntlet$cacheLayerStorage(Map map, Object key, Function mappingFunction) {
		if (key == gauntlet$layer0 && gauntlet$storage0 != null) {
			return gauntlet$storage0;
		}
		if (key == gauntlet$layer1 && gauntlet$storage1 != null) {
			return gauntlet$storage1;
		}
		if (key == gauntlet$layer2 && gauntlet$storage2 != null) {
			return gauntlet$storage2;
		}
		Object storage = map.computeIfAbsent(key, mappingFunction);
		if (key instanceof SingleQuadParticle.Layer layer && storage != null) {
			gauntlet$layer2 = gauntlet$layer1;
			gauntlet$storage2 = gauntlet$storage1;
			gauntlet$layer1 = gauntlet$layer0;
			gauntlet$storage1 = gauntlet$storage0;
			gauntlet$layer0 = layer;
			gauntlet$storage0 = storage;
		}
		return storage;
	}

	@Inject(method = "clear", at = @At("HEAD"))
	private void gauntlet$clearLayerCache(CallbackInfo ci) {
		for (int i = 0; i < gauntlet$gpuRunCount; i++) {
			gauntlet$gpuRuns[i] = null;
		}
		gauntlet$gpuRunCount = 0;
		gauntlet$layer0 = null;
		gauntlet$storage0 = null;
		gauntlet$layer1 = null;
		gauntlet$storage1 = null;
		gauntlet$layer2 = null;
		gauntlet$storage2 = null;
	}
}
