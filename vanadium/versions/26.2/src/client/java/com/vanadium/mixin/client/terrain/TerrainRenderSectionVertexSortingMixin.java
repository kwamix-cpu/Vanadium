package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.FastVertexSorting;
import com.vanadium.render.terrain.SectionBuildOrder;
import com.vanadium.render.terrain.SectionMeshRenderCache;
import com.vanadium.render.terrain.SectionMeshSwapHook;
import com.vanadium.render.terrain.TerrainFeatures;
import com.vanadium.render.terrain.TerrainTopology;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Swaps the translucent section sorter for the stable radix sorter, caches
 * {@code uploadedTime + fadeDuration}, computes the (eased) fade visibility without going
 * through {@code getVisibility}, mirrors the active {@link SectionMeshRenderCache}
 * and block-entity presence flag (while leaving {@code getSectionMesh()} untouched for
 * vanilla {@code SectionOcclusionGraph} CAS visibility), and bumps {@link TerrainTopology}
 * whenever the section's mesh changes.
 */
@Mixin(SectionRenderDispatcher.RenderSection.class)
public abstract class TerrainRenderSectionVertexSortingMixin implements SectionMeshSwapHook {
	@Shadow @Final public AtomicReference<SectionMesh> sectionMesh;
	@Shadow private long uploadedTime;
	@Shadow private long fadeDuration;

	@Unique private long vanadium$fadeEndMs;
	@Unique private volatile @Nullable SectionMeshRenderCache vanadium$compiledCache;
	@Unique private volatile boolean vanadium$hasBlockEntities;
	@Unique private long vanadium$publishedThrough; // guarded by sectionMesh

	/** Returning the incoming mesh means the swap was rejected. Skip graph and fade updates too. */
	@Inject(method = "setSectionMesh", cancellable = true,
		at = @At(value = "INVOKE", target = "Ljava/util/function/Consumer;accept(Ljava/lang/Object;)V"))
	private void vanadium$skipRejectedUpdate(SectionMesh incoming, CallbackInfoReturnable<SectionMesh> cir,
			@Local(ordinal = 1) SectionMesh retired) {
		if (incoming == retired) cir.setReturnValue(retired);
	}

	@Unique
	private static long vanadium$saturatingAdd(long base, long delta) {
		if (delta <= 0L) {
			return base;
		}
		return base > Long.MAX_VALUE - delta ? Long.MAX_VALUE : base + delta;
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void vanadium$initFadeEnd(CallbackInfo ci) {
		this.vanadium$fadeEndMs = vanadium$saturatingAdd(this.uploadedTime, this.fadeDuration);
		synchronized (this.sectionMesh) {
			SectionMesh cur = this.sectionMesh.get();
			this.vanadium$compiledCache = cur instanceof SectionMeshRenderCache cache ? cache : null;
			this.vanadium$hasBlockEntities = cur != null && !cur.getRenderableBlockEntities().isEmpty();
		}
	}

	/**
	 * Serializes {@code sectionMesh.getAndSet(...)} with mirror publication across both
	 * {@code setSectionMesh} (compile workers) and {@code reset} (render thread) so a stale
	 * reset can never overwrite a newer block-entity flag, while bracketing the publish with
	 * {@link TerrainTopology#beginBlockEntityPublish(boolean, boolean)} so concurrent extractors
	 * fall back to live mesh scans only during changes in section membership.
	 */
	@Redirect(
		method = {"setSectionMesh", "reset"},
		at = @At(
			value = "INVOKE",
			target = "Ljava/util/concurrent/atomic/AtomicReference;getAndSet(Ljava/lang/Object;)Ljava/lang/Object;"
		)
	)
	private Object vanadium$publishSectionMesh(
		AtomicReference<SectionMesh> ref,
		Object newMeshObj
	) {
		if (ref != this.sectionMesh) {
			return ref.getAndSet((SectionMesh) newMeshObj);
		}
		SectionMesh newMesh = (SectionMesh) newMeshObj;
		SectionMeshRenderCache newCache = newMesh instanceof SectionMeshRenderCache cache ? cache : null;
		boolean newHasBe = newMesh != null && !newMesh.getRenderableBlockEntities().isEmpty();
		SectionMesh prev;
		synchronized (this.sectionMesh) {
			long id = newMesh instanceof SectionBuildOrder.Tagged tagged ? tagged.vanadium$buildId() : 0;
			if (SectionBuildOrder.stale(vanadium$publishedThrough, id)) {
				// The caller releases the returned mesh. Retire the late upload
				// without disturbing the live draw list or its block entities.
				return newMesh;
			}
			boolean changed = TerrainTopology.beginBlockEntityPublish(this.vanadium$hasBlockEntities, newHasBe);
			try {
				prev = ref.getAndSet(newMesh);
				vanadium$publishedThrough = id != 0 ? id : SectionBuildOrder.resetThrough();
				this.vanadium$compiledCache = newCache;
				if (changed) this.vanadium$hasBlockEntities = newHasBe;
			} finally {
				TerrainTopology.endBlockEntityPublish(changed);
			}
		}
		TerrainTopology.bumpTopology();
		return prev;
	}

	@Inject(method = "setSectionMesh", at = @At("RETURN"))
	private void vanadium$refreshFadeEndOnSwap(SectionMesh mesh, CallbackInfoReturnable<SectionMesh> cir) {
		this.vanadium$fadeEndMs = vanadium$saturatingAdd(this.uploadedTime, this.fadeDuration);
	}

	@Inject(method = {"reset", "setFadeDuration"}, at = @At("RETURN"))
	private void vanadium$refreshFadeEnd(CallbackInfo ci) {
		this.vanadium$fadeEndMs = vanadium$saturatingAdd(this.uploadedTime, this.fadeDuration);
	}

	@Override
	public long vanadium$fadeEndMs() {
		return this.vanadium$fadeEndMs;
	}

	@Override
	public float vanadium$visibility(long now, boolean smoothChunkFade) {
		if (now >= this.vanadium$fadeEndMs) {
			return 1.0f;
		}
		long duration = this.fadeDuration;
		if (duration <= 0L) {
			return 1.0f;
		}
		long elapsed = now - this.uploadedTime;
		if (elapsed <= 0L) {
			return 0.0f;
		}
		if (elapsed >= duration) {
			return 1.0f;
		}
		float linear = (float) elapsed / (float) duration;
		if (smoothChunkFade && linear > 0.0f && linear < 1.0f) {
			float inv = 1.0f - linear;
			return 1.0f - inv * inv * inv;
		}
		return linear;
	}

	@Override
	public @Nullable SectionMeshRenderCache vanadium$compiledCache() {
		return this.vanadium$compiledCache;
	}

	@Override
	public boolean vanadium$hasBlockEntities() {
		return this.vanadium$hasBlockEntities;
	}

	@WrapOperation(
		method = "createVertexSorting",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexSorting;byDistance(FFF)Lcom/mojang/blaze3d/vertex/VertexSorting;")
	)
	private VertexSorting vanadium$radixSorting(float x, float y, float z, Operation<VertexSorting> original) {
		if (TerrainFeatures.fastTranslucentSort()) {
			try {
				return FastVertexSorting.forCurrentThread(x, y, z);
			} catch (Throwable t) {
				TerrainFeatures.disableSort(t);
			}
		}
		return original.call(x, y, z);
	}
}
