package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.DispatchSettings;
import com.vanadium.render.backend.GlStateCache;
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
	@Unique private static final int VANADIUM_CACHE_SIZE = 128;
	@Unique private static final int VANADIUM_CACHE_MASK = VANADIUM_CACHE_SIZE - 1;
	@Unique private final VertexFormat[] vanadium$singleKeys = new VertexFormat[VANADIUM_CACHE_SIZE];
	@Unique private final VertexArray[] vanadium$singleArrays = new VertexArray[VANADIUM_CACHE_SIZE];
	@Unique private final VertexFormat[][] vanadium$multiSnapshots = new VertexFormat[VANADIUM_CACHE_SIZE][];
	@Unique private final VertexArray[] vanadium$multiArrays = new VertexArray[VANADIUM_CACHE_SIZE];

	// Per-call state for this render-thread-only, non-reentrant bindVertexArray method.
	// Reset unconditionally on every entry to vanadium$useIdentityKey and on RETURN.
	@Unique private int vanadium$pendingSlot = -1;
	@Unique private boolean vanadium$pendingSingle;
	@Unique private boolean vanadium$pendingHit;
	@Unique private VertexFormat vanadium$pendingSingleFormat;
	@Unique private VertexArray vanadium$pendingDirectHitArray;
	// 1-entry MRU on exact multi-buffer pipeline array identity (immutable per pipeline).
	@Unique private Object[] vanadium$lastMultiRef;
	@Unique private VertexFormat[] vanadium$lastMultiSnapshot;
	@Unique private VertexArray vanadium$lastMultiArray;

	@Unique
	private static boolean vanadium$sameFormats(VertexFormat[] snapshot, Object[] elements) {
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
	private List<?> vanadium$useIdentityKey(Object[] elements, Operation<List<?>> original) {
		this.vanadium$pendingSlot = -1;
		this.vanadium$pendingSingle = false;
		this.vanadium$pendingHit = false;
		this.vanadium$pendingSingleFormat = null;
		this.vanadium$pendingDirectHitArray = null;
		if (!DispatchSettings.glDispatch() || elements == null || elements.length == 0) {
			return original.call((Object) elements);
		}
		if (elements.length == 1) {
			// Vanilla permits null format slots; never match empty null cache slots.
			if (!(elements[0] instanceof VertexFormat format)) {
				return original.call((Object) elements);
			}
			int h = System.identityHashCode(format);
			int slot = (h ^ (h >>> 16)) & VANADIUM_CACHE_MASK;
			this.vanadium$pendingSlot = slot;
			this.vanadium$pendingSingle = true;
			this.vanadium$pendingSingleFormat = format;
			if (this.vanadium$singleKeys[slot] == format && this.vanadium$singleArrays[slot] != null) {
				this.vanadium$pendingHit = true;
				return null; // The paired Map.get wrapper returns the cached VAO.
			}
			return original.call((Object) elements);
		}
		if (elements == this.vanadium$lastMultiRef && this.vanadium$lastMultiArray != null
				&& vanadium$sameFormats(this.vanadium$lastMultiSnapshot, elements)) {
			this.vanadium$pendingHit = true;
			this.vanadium$pendingDirectHitArray = this.vanadium$lastMultiArray;
			return null;
		}
		int h = 1;
		for (int i = 0; i < elements.length; i++) {
			h = 31 * h + System.identityHashCode(elements[i]);
		}
		int slot = (h ^ (h >>> 16)) & VANADIUM_CACHE_MASK;
		this.vanadium$pendingSlot = slot;
		VertexFormat[] snap = this.vanadium$multiSnapshots[slot];
		VertexArray hitArr = this.vanadium$multiArrays[slot];
		if (hitArr != null && vanadium$sameFormats(snap, elements)) {
			this.vanadium$pendingHit = true;
			this.vanadium$lastMultiRef = elements;
			this.vanadium$lastMultiSnapshot = snap;
			this.vanadium$lastMultiArray = hitArr;
			return null;
		}
		// 2-way linear probe fallback avoids direct-mapped hash collisions & repeated formats.clone().
		int slot2 = (slot + 1) & VANADIUM_CACHE_MASK;
		VertexFormat[] snap2 = this.vanadium$multiSnapshots[slot2];
		VertexArray hitArr2 = this.vanadium$multiArrays[slot2];
		if (hitArr2 != null && vanadium$sameFormats(snap2, elements)) {
			this.vanadium$pendingSlot = slot2;
			this.vanadium$pendingHit = true;
			this.vanadium$lastMultiRef = elements;
			this.vanadium$lastMultiSnapshot = snap2;
			this.vanadium$lastMultiArray = hitArr2;
			return null;
		}
		if (this.vanadium$multiArrays[slot] != null && this.vanadium$multiArrays[slot2] == null) {
			this.vanadium$pendingSlot = slot2;
		}
		return original.call((Object) elements);
	}

	@WrapOperation(method = "bindVertexArray", at = @At(value = "INVOKE",
		target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"))
	private Object vanadium$lookupVertexArray(Map<?, ?> cache, Object key, Operation<Object> original) {
		if (key == null && this.vanadium$pendingHit) {
			VertexArray direct = this.vanadium$pendingDirectHitArray;
			if (direct != null) {
				return direct;
			}
			int slot = this.vanadium$pendingSlot;
			if (slot >= 0) {
				return this.vanadium$pendingSingle
					? this.vanadium$singleArrays[slot]
					: this.vanadium$multiArrays[slot];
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
	private void vanadium$skipRedundantVaoBind(int vaoId) {
		if (DispatchSettings.glDispatch() && GlStateCache.isVertexArrayBound(vaoId)) {
			return;
		}
		GlStateManager._glBindVertexArray(vaoId);
	}

	@ModifyReturnValue(method = "bindVertexArray", at = @At("RETURN"))
	private VertexArray vanadium$rememberVertexArray(VertexArray result,
			@Local(argsOnly = true) VertexFormat[] formats) {
		int slot = this.vanadium$pendingSlot;
		boolean hit = this.vanadium$pendingHit;
		boolean single = this.vanadium$pendingSingle;
		VertexFormat singleFmt = this.vanadium$pendingSingleFormat;
		this.vanadium$pendingSlot = -1;
		this.vanadium$pendingSingle = false;
		this.vanadium$pendingHit = false;
		this.vanadium$pendingSingleFormat = null;
		this.vanadium$pendingDirectHitArray = null;
		if (hit || slot < 0 || result == null) {
			return result;
		}
		if (single) {
			if (singleFmt != null) {
				this.vanadium$singleKeys[slot] = singleFmt;
				this.vanadium$singleArrays[slot] = result;
			}
		} else if (formats != null && formats.length > 1) {
			VertexFormat[] snap = formats.clone();
			this.vanadium$multiSnapshots[slot] = snap;
			this.vanadium$multiArrays[slot] = result;
			this.vanadium$lastMultiRef = formats;
			this.vanadium$lastMultiSnapshot = snap;
			this.vanadium$lastMultiArray = result;
		}
		return result;
	}
}
