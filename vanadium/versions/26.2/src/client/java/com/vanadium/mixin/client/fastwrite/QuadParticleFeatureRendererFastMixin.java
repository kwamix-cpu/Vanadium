package com.vanadium.mixin.client.fastwrite;

import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.QuadParticleFeatureRenderer;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Avoids allocating {@code IdentityHashMap} (default 64-slot table), {@code PreparedGroup}, and an
 * entire empty GPU {@code RenderPass} ({@code VulkanRenderPass} / {@code GlRenderPass} +
 * {@code RenderPassDescriptor}) when a particle submit group has zero matching layers in MC 26.2.
 *
 * <p>Preserves {@code this.groups} sequential indexing by pushing one of two immutable empty
 * {@code PreparedGroup} singletons while leaving non-empty groups' {@code IdentityHashMap} capacity
 * (and thus translucent layer draw order) unchanged.
 */
@Mixin(QuadParticleFeatureRenderer.class)
abstract class QuadParticleFeatureRendererFastMixin {
	@Shadow @Final private List<Object> groups;

	@Unique private static final Object VANADIUM$EMPTY_SOLID;
	@Unique private static final Object VANADIUM$EMPTY_TRANSLUCENT;
	@Unique private boolean vanadium$hasNonEmptyGroup;
	@Unique private final ArrayList<IdentityHashMap<?, ?>> vanadium$mapPool = new ArrayList<>(4);
	@Unique private final ArrayList<IdentityHashMap<?, ?>> vanadium$activeMaps = new ArrayList<>(4);

	static {
		Object emptySolid = null;
		Object emptyTranslucent = null;
		try {
			Class<?> pgClass = Class.forName("net.minecraft.client.renderer.feature.QuadParticleFeatureRenderer$PreparedGroup");
			MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(pgClass, MethodHandles.lookup());
			MethodHandle ctor = lookup.findConstructor(pgClass, MethodType.methodType(void.class, Map.class, boolean.class));
			emptySolid = ctor.invoke(Collections.emptyMap(), false);
			emptyTranslucent = ctor.invoke(Collections.emptyMap(), true);
		} catch (Throwable ignored) {
			emptySolid = null;
			emptyTranslucent = null;
		}
		VANADIUM$EMPTY_SOLID = emptySolid;
		VANADIUM$EMPTY_TRANSLUCENT = emptyTranslucent;
	}

	@Inject(method = "prepareGroup", at = @At("HEAD"), cancellable = true)
	private void vanadium$skipEmptyParticleGroup(FeatureFrameContext frameContext,
												 List<QuadParticleFeatureRenderer.Submit> submits,
												 boolean strictlyOrdered,
												 CallbackInfo ci) {
		if (submits.isEmpty()) {
			return;
		}
		if (VANADIUM$EMPTY_SOLID == null) {
			this.vanadium$hasNonEmptyGroup = true;
			return;
		}
		for (int i = 0, n = submits.size(); i < n; i++) {
			QuadParticleFeatureRenderer.Submit submit = submits.get(i);
			QuadParticleRenderState state = submit.particles();
			if (state.isEmpty()) {
				continue;
			}
			boolean wantTranslucent = submit.translucent();
			for (SingleQuadParticle.Layer layer : state.layers()) {
				if (layer.translucent() == wantTranslucent) {
					// At least one matching layer exists; let vanilla prepare the group.
					this.vanadium$hasNonEmptyGroup = true;
					return;
				}
			}
		}
		boolean firstTranslucent = submits.getFirst().translucent();
		this.groups.add(firstTranslucent ? VANADIUM$EMPTY_TRANSLUCENT : VANADIUM$EMPTY_SOLID);
		ci.cancel();
	}

	@Redirect(
		method = "prepareGroup",
		at = @At(value = "NEW", target = "()Ljava/util/IdentityHashMap;")
	)
	private IdentityHashMap<?, ?> vanadium$borrowParticleLayerMap() {
		int size = this.vanadium$mapPool.size();
		IdentityHashMap<?, ?> map = size > 0 ? this.vanadium$mapPool.remove(size - 1) : new IdentityHashMap<>();
		this.vanadium$activeMaps.add(map);
		return map;
	}

	@Inject(method = "finishPrepare", at = @At("HEAD"), cancellable = true)
	private void vanadium$skipEmptyFinishPrepare(FeatureFrameContext frameContext, CallbackInfo ci) {
		if (!this.vanadium$hasNonEmptyGroup) {
			ci.cancel();
		}
	}

	@Inject(method = "executeGroup", at = @At("HEAD"), cancellable = true)
	private void vanadium$skipEmptyRenderPass(FeatureFrameContext frameContext, int groupIndex,
											  List<QuadParticleFeatureRenderer.Submit> submits,
											  boolean strictlyOrdered, CallbackInfo ci) {
		if (VANADIUM$EMPTY_SOLID == null) {
			return;
		}
		Object group = this.groups.get(groupIndex);
		if (group == VANADIUM$EMPTY_SOLID || group == VANADIUM$EMPTY_TRANSLUCENT) {
			ci.cancel();
		}
	}

	@Inject(method = "finishExecute", at = @At("TAIL"))
	private void vanadium$resetNonEmptyFlag(FeatureFrameContext frameContext, CallbackInfo ci) {
		this.vanadium$hasNonEmptyGroup = false;
		for (int i = 0, n = this.vanadium$activeMaps.size(); i < n; i++) {
			IdentityHashMap<?, ?> map = this.vanadium$activeMaps.get(i);
			map.clear();
			if (this.vanadium$mapPool.size() < 8) {
				this.vanadium$mapPool.add(map);
			}
		}
		this.vanadium$activeMaps.clear();
	}
}
