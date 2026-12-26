package com.vanadium.mixin.client.particle;

import com.vanadium.mixin.client.fastwrite.QuadParticleStorageAccess;
import com.vanadium.render.culling.QuadParticleStateDirectAccess;
import com.vanadium.render.instancing.ParticleGpuFrame;
import com.vanadium.render.instancing.ParticleGpuRunHolder;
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
 * {@link com.vanadium.render.culling.ParticleCullingManager}. Also holds this frame's GPU-instanced
 * particle runs per layer ({@link ParticleGpuRunHolder}).
 */
@Mixin(QuadParticleRenderState.class)
abstract class QuadParticleRenderStateLayerCacheMixin implements QuadParticleStateDirectAccess, ParticleGpuRunHolder {
	@Shadow @Final private Map<SingleQuadParticle.Layer, ?> particles;
	@Shadow private int particleCount;

	@Unique private SingleQuadParticle.Layer vanadium$layer0;
	@Unique private Object vanadium$storage0;
	@Unique private SingleQuadParticle.Layer vanadium$layer1;
	@Unique private Object vanadium$storage1;
	@Unique private SingleQuadParticle.Layer vanadium$layer2;
	@Unique private Object vanadium$storage2;
	@Unique private ParticleGpuFrame.Run[] vanadium$gpuRuns = new ParticleGpuFrame.Run[4];
	@Unique private int vanadium$gpuRunCount;
	@Unique private long vanadium$gpuRunFrame = -1L;

	@Override
	public @Nullable Object vanadium$storageForLayer(SingleQuadParticle.Layer layer) {
		if (layer == vanadium$layer0) {
			return vanadium$storage0;
		}
		if (layer == vanadium$layer1) {
			return vanadium$storage1;
		}
		if (layer == vanadium$layer2) {
			return vanadium$storage2;
		}
		Object storage = this.particles.get(layer);
		if (storage != null) {
			vanadium$layer2 = vanadium$layer1;
			vanadium$storage2 = vanadium$storage1;
			vanadium$layer1 = vanadium$layer0;
			vanadium$storage1 = vanadium$storage0;
			vanadium$layer0 = layer;
			vanadium$storage0 = storage;
		}
		return storage;
	}

	@Override
	public void vanadium$addParticleCount(int delta) {
		this.particleCount += delta;
	}

	@Override
	public ParticleGpuFrame.@Nullable Run vanadium$gpuRun(SingleQuadParticle.Layer layer) {
		if (vanadium$gpuRunFrame != ParticleGpuFrame.frame()) {
			return null;
		}
		for (int i = 0; i < vanadium$gpuRunCount; i++) {
			ParticleGpuFrame.Run run = vanadium$gpuRuns[i];
			if (run.layer == layer) {
				return run;
			}
		}
		return null;
	}

	@Override
	public void vanadium$addGpuRun(ParticleGpuFrame.Run run) {
		long frame = ParticleGpuFrame.frame();
		if (vanadium$gpuRunFrame != frame) {
			vanadium$gpuRunFrame = frame;
			vanadium$gpuRunCount = 0;
		}
		if (vanadium$gpuRunCount == vanadium$gpuRuns.length) {
			vanadium$gpuRuns = Arrays.copyOf(vanadium$gpuRuns, vanadium$gpuRunCount * 2);
		}
		vanadium$gpuRuns[vanadium$gpuRunCount++] = run;
	}

	@Override
	public boolean vanadium$hasGpuRuns() {
		return vanadium$gpuRunFrame == ParticleGpuFrame.frame() && vanadium$gpuRunCount > 0;
	}

	@Override
	public void vanadium$ensureLayer(SingleQuadParticle.Layer layer) {
		if (this.particles.get(layer) != null) {
			return;
		}
		// Creates the storage through vanilla's own computeIfAbsent, then drops the placeholder quad.
		((QuadParticleRenderState) (Object) this).add(layer, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0, 0);
		if (this.particles.get(layer) instanceof QuadParticleStorageAccess storage) {
			storage.vanadium$setCount(storage.vanadium$count() - 1);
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
	private Object vanadium$cacheLayerStorage(Map map, Object key, Function mappingFunction) {
		if (key == vanadium$layer0 && vanadium$storage0 != null) {
			return vanadium$storage0;
		}
		if (key == vanadium$layer1 && vanadium$storage1 != null) {
			return vanadium$storage1;
		}
		if (key == vanadium$layer2 && vanadium$storage2 != null) {
			return vanadium$storage2;
		}
		Object storage = map.computeIfAbsent(key, mappingFunction);
		if (key instanceof SingleQuadParticle.Layer layer && storage != null) {
			vanadium$layer2 = vanadium$layer1;
			vanadium$storage2 = vanadium$storage1;
			vanadium$layer1 = vanadium$layer0;
			vanadium$storage1 = vanadium$storage0;
			vanadium$layer0 = layer;
			vanadium$storage0 = storage;
		}
		return storage;
	}

	@Inject(method = "clear", at = @At("HEAD"))
	private void vanadium$clearLayerCache(CallbackInfo ci) {
		for (int i = 0; i < vanadium$gpuRunCount; i++) {
			vanadium$gpuRuns[i] = null;
		}
		vanadium$gpuRunCount = 0;
		vanadium$layer0 = null;
		vanadium$storage0 = null;
		vanadium$layer1 = null;
		vanadium$storage1 = null;
		vanadium$layer2 = null;
		vanadium$storage2 = null;
	}
}
