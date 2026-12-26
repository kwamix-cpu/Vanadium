package com.gauntlet.mixin.client.backend;

import com.gauntlet.render.backend.DispatchSettings;
import com.gauntlet.render.backend.GlStateCache;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.VertexArrayCache.VertexArray;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.List;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Direct-mapped VAO lookup cache for MC 26.2 OpenGL {@code VertexArrayCache$Separate}.
 * {@code GlCommandEncoder} passes each pipeline's per-pipeline {@code vertexFormatPerBuffer} array
 * (~100+ distinct pipeline arrays sharing ~15 distinct {@link VertexFormat} instances), which
 * thrashes a 32-slot array-identity table. Keying single-element bindings directly by
 * {@code elements[0]} ({@link VertexFormat} identity) collapses ~100+ pipelines to ~15 keys in 32
 * slots while also preserving {@code stepRate} (strictly stronger than {@link VertexFormat#equals})
 * and eliminating {@code @Share} local-ref box allocations on the render-thread non-reentrant path.
 */
@Mixin(targets = "com.mojang.blaze3d.opengl.VertexArrayCache$Separate")
abstract class SeparateVertexArrayCacheMixin {
	@Unique private static final int GAUNTLET_CACHE_SIZE = 128;
	@Unique private static final int GAUNTLET_CACHE_MASK = GAUNTLET_CACHE_SIZE - 1;
	@Unique private final VertexFormat[] gauntlet$singleKeys = new VertexFormat[GAUNTLET_CACHE_SIZE];
	@Unique private final VertexArray[] gauntlet$singleArrays = new VertexArray[GAUNTLET_CACHE_SIZE];
	@Unique private final VertexFormat[][] gauntlet$multiSnapshots = new VertexFormat[GAUNTLET_CACHE_SIZE][];
	@Unique private final VertexArray[] gauntlet$multiArrays = new VertexArray[GAUNTLET_CACHE_SIZE];

	// Per-call state for this render-thread-only, non-reentrant bindVertexArray method.
	// Reset unconditionally on every entry to gauntlet$useIdentityKey and on RETURN.
	@Unique private int gauntlet$pendingSlot = -1;
	@Unique private boolean gauntlet$pendingSingle;
	@Unique private boolean gauntlet$pendingHit;
	@Unique private VertexFormat gauntlet$pendingSingleFormat;
	@Unique private VertexArray gauntlet$pendingDirectHitArray;
	// 1-entry MRU on exact multi-buffer pipeline array identity (immutable per pipeline).
	@Unique private Object[] gauntlet$lastMultiRef;
	@Unique private VertexFormat[] gauntlet$lastMultiSnapshot;
	@Unique private VertexArray gauntlet$lastMultiArray;

	@Unique
	private static boolean gauntlet$sameFormats(VertexFormat[] snapshot, Object[] elements) {
		if (snapshot == null || snapshot.length != elements.length) {
			return false;
		}
		for (int i = 0; i < snapshot.length; i++) {
			if (snapshot[i] != elements[i]) {
				return false;
			}
		}
		return true;
	}

	@WrapOperation(method = "bindVertexArray", at = @At(value = "INVOKE",
		target = "Ljava/util/Arrays;asList([Ljava/lang/Object;)Ljava/util/List;"))
	private List<?> gauntlet$useIdentityKey(Object[] elements, Operation<List<?>> original) {
		this.gauntlet$pendingSlot = -1;
		this.gauntlet$pendingSingle = false;
		this.gauntlet$pendingHit = false;
		this.gauntlet$pendingSingleFormat = null;
		this.gauntlet$pendingDirectHitArray = null;
		if (!DispatchSettings.glDispatch() || elements == null || elements.length == 0) {
			return original.call((Object) elements);
		}
		if (elements.length == 1) {
			// Vanilla permits null format slots; never match empty null cache slots.
			if (!(elements[0] instanceof VertexFormat format)) {
				return original.call((Object) elements);
			}
			int h = System.identityHashCode(format);
			int slot = (h ^ (h >>> 16)) & GAUNTLET_CACHE_MASK;
			this.gauntlet$pendingSlot = slot;
			this.gauntlet$pendingSingle = true;
			this.gauntlet$pendingSingleFormat = format;
			if (this.gauntlet$singleKeys[slot] == format && this.gauntlet$singleArrays[slot] != null) {
				this.gauntlet$pendingHit = true;
				return null; // The paired Map.get wrapper returns the cached VAO.
			}
			return original.call((Object) elements);
		}
		if (elements == this.gauntlet$lastMultiRef && this.gauntlet$lastMultiArray != null
				&& gauntlet$sameFormats(this.gauntlet$lastMultiSnapshot, elements)) {
			this.gauntlet$pendingHit = true;
			this.gauntlet$pendingDirectHitArray = this.gauntlet$lastMultiArray;
			return null;
		}
		int h = 1;
		for (int i = 0; i < elements.length; i++) {
			h = 31 * h + System.identityHashCode(elements[i]);
		}
		int slot = (h ^ (h >>> 16)) & GAUNTLET_CACHE_MASK;
		this.gauntlet$pendingSlot = slot;
		VertexFormat[] snap = this.gauntlet$multiSnapshots[slot];
		VertexArray hitArr = this.gauntlet$multiArrays[slot];
		if (hitArr != null && gauntlet$sameFormats(snap, elements)) {
			this.gauntlet$pendingHit = true;
			this.gauntlet$lastMultiRef = elements;
			this.gauntlet$lastMultiSnapshot = snap;
			this.gauntlet$lastMultiArray = hitArr;
			return null;
		}
		// 2-way linear probe fallback avoids direct-mapped hash collisions & repeated formats.clone().
		int slot2 = (slot + 1) & GAUNTLET_CACHE_MASK;
		VertexFormat[] snap2 = this.gauntlet$multiSnapshots[slot2];
		VertexArray hitArr2 = this.gauntlet$multiArrays[slot2];
		if (hitArr2 != null && gauntlet$sameFormats(snap2, elements)) {
			this.gauntlet$pendingSlot = slot2;
			this.gauntlet$pendingHit = true;
			this.gauntlet$lastMultiRef = elements;
			this.gauntlet$lastMultiSnapshot = snap2;
			this.gauntlet$lastMultiArray = hitArr2;
			return null;
		}
		if (this.gauntlet$multiArrays[slot] != null && this.gauntlet$multiArrays[slot2] == null) {
			this.gauntlet$pendingSlot = slot2;
		}
		return original.call((Object) elements);
	}

	@WrapOperation(method = "bindVertexArray", at = @At(value = "INVOKE",
		target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"))
	private Object gauntlet$lookupVertexArray(Map<?, ?> cache, Object key, Operation<Object> original) {
		if (key == null && this.gauntlet$pendingHit) {
			VertexArray direct = this.gauntlet$pendingDirectHitArray;
			if (direct != null) {
				return direct;
			}
			int slot = this.gauntlet$pendingSlot;
			if (slot >= 0) {
				return this.gauntlet$pendingSingle
					? this.gauntlet$singleArrays[slot]
					: this.gauntlet$multiArrays[slot];
			}
		}
		return original.call(cache, key);
	}

	// The hit path re-binds vao.id on every draw — even when that exact VAO is already bound
	// from the previous draw. GlStateCache tracks the true bound VAO (all binds route through
	// GlStateManager._glBindVertexArray), so skip the redundant driver call. Plain @Redirect
	// avoids @WrapOperation's per-draw Object[]{Integer} varargs boxing (~9.4 MB / 6s).
	@Redirect(method = "bindVertexArray", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/opengl/GlStateManager;_glBindVertexArray(I)V"))
	private void gauntlet$skipRedundantVaoBind(int vaoId) {
		if (DispatchSettings.glDispatch() && GlStateCache.isVertexArrayBound(vaoId)) {
			return;
		}
		GlStateManager._glBindVertexArray(vaoId);
	}

	@ModifyReturnValue(method = "bindVertexArray", at = @At("RETURN"))
	private VertexArray gauntlet$rememberVertexArray(VertexArray result,
			@Local(argsOnly = true) VertexFormat[] formats) {
		int slot = this.gauntlet$pendingSlot;
		boolean hit = this.gauntlet$pendingHit;
		boolean single = this.gauntlet$pendingSingle;
		VertexFormat singleFmt = this.gauntlet$pendingSingleFormat;
		this.gauntlet$pendingSlot = -1;
		this.gauntlet$pendingSingle = false;
		this.gauntlet$pendingHit = false;
		this.gauntlet$pendingSingleFormat = null;
		this.gauntlet$pendingDirectHitArray = null;
		if (hit || slot < 0 || result == null) {
			return result;
		}
		if (single) {
			if (singleFmt != null) {
				this.gauntlet$singleKeys[slot] = singleFmt;
				this.gauntlet$singleArrays[slot] = result;
			}
		} else if (formats != null && formats.length > 1) {
			VertexFormat[] snap = formats.clone();
			this.gauntlet$multiSnapshots[slot] = snap;
			this.gauntlet$multiArrays[slot] = result;
			this.gauntlet$lastMultiRef = formats;
			this.gauntlet$lastMultiSnapshot = snap;
			this.gauntlet$lastMultiArray = result;
		}
		return result;
	}
}
