package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.CompactNonNullIterable;
import com.vanadium.render.backend.FeatureRendererMapFastAccess;
import java.lang.reflect.Method;
import java.util.Collections;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureRendererMap;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces {@link FeatureRendererMap#values()}'s per-call Guava {@code Iterables.filter} +
 * {@code Arrays.asList} + {@code Iterators$5} wrapper chain (invoked twice per
 * {@code FeatureRenderDispatcher.prepareFrameWithContext}) with compact non-null snapshots rebuilt
 * only when {@link FeatureRendererMap#put} mutates the table, plus filtered views containing only
 * renderers that actually override {@code beginPrepare} or {@code finishPrepare}.
 */
@Mixin(value = FeatureRendererMap.class, priority = 500)
abstract class FeatureRendererMapFastMixin implements FeatureRendererMapFastAccess {
	@Shadow private FeatureRenderer<?>[] renderers;

	@Unique private final CompactNonNullIterable<FeatureRenderer<?>> vanadium$values = new CompactNonNullIterable<>();
	@Unique private final CompactNonNullIterable<FeatureRenderer<?>> vanadium$beginValues = new CompactNonNullIterable<>();
	@Unique private final CompactNonNullIterable<FeatureRenderer<?>> vanadium$finishValues = new CompactNonNullIterable<>();
	@Unique private boolean vanadium$hasBeginPrepare;
	@Unique private boolean vanadium$hasFinishPrepare;
	@Unique private boolean vanadium$valuesDirty = true;

	@Inject(method = "put", at = @At("TAIL"))
	private void vanadium$markValuesDirty(FeatureRendererType<?> type, FeatureRenderer<?> renderer, CallbackInfo ci) {
		this.vanadium$valuesDirty = true;
	}

	@Unique
	private static boolean vanadium$overridesLifecycle(Class<?> cls, String name) {
		try {
			Method m = cls.getMethod(name, FeatureFrameContext.class);
			return m.getDeclaringClass() != FeatureRenderer.class;
		} catch (Throwable t) {
			return true; // Fail safe: invoke if reflection is unavailable.
		}
	}

	@Unique
	private void vanadium$ensureSnapshots() {
		if (!this.vanadium$valuesDirty) {
			return;
		}
		FeatureRenderer<?>[] all = this.renderers;
		this.vanadium$values.rebuild(all);
		int beginCount = 0;
		int finishCount = 0;
		FeatureRenderer<?>[] beginArr = new FeatureRenderer<?>[all.length];
		FeatureRenderer<?>[] finishArr = new FeatureRenderer<?>[all.length];
		for (FeatureRenderer<?> r : all) {
			if (r == null) {
				continue;
			}
			Class<?> cls = r.getClass();
			if (vanadium$overridesLifecycle(cls, "beginPrepare")) {
				beginArr[beginCount++] = r;
			}
			if (vanadium$overridesLifecycle(cls, "finishPrepare")) {
				finishArr[finishCount++] = r;
			}
		}
		this.vanadium$hasBeginPrepare = beginCount > 0;
		this.vanadium$hasFinishPrepare = finishCount > 0;
		this.vanadium$beginValues.rebuild(beginArr);
		this.vanadium$finishValues.rebuild(finishArr);
		this.vanadium$valuesDirty = false;
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates per-frame {@code Arrays$ArrayList}, {@code Iterables$4}, and Guava
	 *         {@code Iterators$5} allocations on every {@code FeatureRenderDispatcher} frame pass.
	 */
	@Overwrite
	public Iterable<FeatureRenderer<?>> values() {
		vanadium$ensureSnapshots();
		return this.vanadium$values;
	}

	@Override
	public Iterable<FeatureRenderer<?>> vanadium$beginPrepareValues() {
		vanadium$ensureSnapshots();
		return this.vanadium$hasBeginPrepare ? this.vanadium$beginValues : Collections.emptyList();
	}

	@Override
	public Iterable<FeatureRenderer<?>> vanadium$finishPrepareValues() {
		vanadium$ensureSnapshots();
		return this.vanadium$hasFinishPrepare ? this.vanadium$finishValues : Collections.emptyList();
	}
}
