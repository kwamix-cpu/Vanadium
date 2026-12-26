package com.vanadium.mixin.client.culling;

import com.vanadium.render.culling.EntityOcclusionManager;
import com.vanadium.render.culling.EntityVisibilityCache;
import com.vanadium.render.culling.EntitySweepMemo;
import com.vanadium.render.culling.RendererTypeCache;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class EntityRenderCacheMixin implements RendererTypeCache, EntityVisibilityCache {
	@Unique private Object vanadium$dispatcher, vanadium$cachedRenderer;
	@Unique private long vanadium$renderGeneration;
	@Unique private long vanadium$excludeEpoch = Long.MIN_VALUE;
	@Unique private int vanadium$excludeFlags;
	@Unique private EntitySweepMemo vanadium$sweep;

	@Override public EntitySweepMemo vanadium$sweepMemo() {
		if (vanadium$sweep == null) vanadium$sweep = new EntitySweepMemo();
		return vanadium$sweep;
	}

	@Override public Object vanadium$renderer(Object dispatcher, long generation) {
		return dispatcher == vanadium$dispatcher && generation == vanadium$renderGeneration ? vanadium$cachedRenderer : null;
	}
	@Override public void vanadium$renderer(Object dispatcher, long generation, Object renderer) {
		vanadium$dispatcher = dispatcher;
		vanadium$renderGeneration = generation;
		vanadium$cachedRenderer = renderer;
	}
	@Override public void vanadium$clearRenderer() {
		vanadium$dispatcher = vanadium$cachedRenderer = null;
	}
	@Override public boolean vanadium$excluded(long epoch) {
		if (vanadium$excludeEpoch != epoch) {
			vanadium$excludeFlags = EntityOcclusionManager.stableExclusionFlags((Entity) (Object) this);
			vanadium$excludeEpoch = epoch;
		}
		return vanadium$excludeFlags != 0;
	}

	@Inject(method = {"removeVehicle", "addPassenger", "removePassenger",
		"onSyncedDataUpdated(Lnet/minecraft/network/syncher/EntityDataAccessor;)V"}, at = @At("RETURN"))
	private void vanadium$invalidateMount(CallbackInfo ci) { vanadium$excludeEpoch = Long.MIN_VALUE; }

	@Inject(method = "startRiding(Lnet/minecraft/world/entity/Entity;ZZ)Z", at = @At("RETURN"))
	private void vanadium$invalidateRider(CallbackInfoReturnable<Boolean> ci) { vanadium$excludeEpoch = Long.MIN_VALUE; }
}
