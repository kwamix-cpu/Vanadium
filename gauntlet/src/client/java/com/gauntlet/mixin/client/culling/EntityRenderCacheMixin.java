package com.gauntlet.mixin.client.culling;

import com.gauntlet.render.culling.EntityOcclusionManager;
import com.gauntlet.render.culling.EntityVisibilityCache;
import com.gauntlet.render.culling.EntitySweepMemo;
import com.gauntlet.render.culling.RendererTypeCache;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
abstract class EntityRenderCacheMixin implements RendererTypeCache, EntityVisibilityCache {
	@Unique private Object gauntlet$dispatcher, gauntlet$cachedRenderer;
	@Unique private long gauntlet$renderGeneration;
	@Unique private long gauntlet$excludeEpoch = Long.MIN_VALUE;
	@Unique private int gauntlet$excludeFlags;
	@Unique private EntitySweepMemo gauntlet$sweep;

	@Override public EntitySweepMemo gauntlet$sweepMemo() {
		if (gauntlet$sweep == null) gauntlet$sweep = new EntitySweepMemo();
		return gauntlet$sweep;
	}

	@Override public Object gauntlet$renderer(Object dispatcher, long generation) {
		return dispatcher == gauntlet$dispatcher && generation == gauntlet$renderGeneration ? gauntlet$cachedRenderer : null;
	}
	@Override public void gauntlet$renderer(Object dispatcher, long generation, Object renderer) {
		gauntlet$dispatcher = dispatcher;
		gauntlet$renderGeneration = generation;
		gauntlet$cachedRenderer = renderer;
	}
	@Override public void gauntlet$clearRenderer() {
		gauntlet$dispatcher = gauntlet$cachedRenderer = null;
	}
	@Override public boolean gauntlet$excluded(long epoch) {
		if (gauntlet$excludeEpoch != epoch) {
			gauntlet$excludeFlags = EntityOcclusionManager.stableExclusionFlags((Entity) (Object) this);
			gauntlet$excludeEpoch = epoch;
		}
		return gauntlet$excludeFlags != 0;
	}

	@Inject(method = {"removeVehicle", "addPassenger", "removePassenger",
		"onSyncedDataUpdated(Lnet/minecraft/network/syncher/EntityDataAccessor;)V"}, at = @At("RETURN"))
	private void gauntlet$invalidateMount(CallbackInfo ci) { gauntlet$excludeEpoch = Long.MIN_VALUE; }

	@Inject(method = "startRiding(Lnet/minecraft/world/entity/Entity;ZZ)Z", at = @At("RETURN"))
	private void gauntlet$invalidateRider(CallbackInfoReturnable<Boolean> ci) { gauntlet$excludeEpoch = Long.MIN_VALUE; }
}
