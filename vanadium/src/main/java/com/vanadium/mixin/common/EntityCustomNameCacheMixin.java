package com.vanadium.mixin.common;

import com.vanadium.core.diagnostics.MixinHealth;
import com.vanadium.engine.common.EntityCustomNameCacheAccess;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces repeated {@code SynchedEntityData.get(DATA_CUSTOM_NAME_VISIBLE)} and
 * {@code SynchedEntityData.get(DATA_CUSTOM_NAME)} lookups inside hot per-entity name-tag checks
 * with direct boolean field reads maintained on every {@code SynchedEntityData} write/sync.
 *
 * <p>Uses {@code @WrapMethod} gated on {@link EntityCustomNameCacheAccess.Accessors#updaterActive}
 * so if {@code SynchedEntityDataCustomNameMixin} did not apply, vanilla getters remain active.
 */
@Mixin(Entity.class)
abstract class EntityCustomNameCacheMixin implements EntityCustomNameCacheAccess {
	@Shadow @Final private static EntityDataAccessor<Optional<Component>> DATA_CUSTOM_NAME;
	@Shadow @Final private static EntityDataAccessor<Boolean> DATA_CUSTOM_NAME_VISIBLE;

	@Unique private static volatile boolean vanadium$updaterConfirmed;
	@Unique private boolean vanadium$hasCustomName;
	@Unique private Component vanadium$customName;
	@Unique private boolean vanadium$customNameVisible;

	@Unique
	private static boolean vanadium$canUseCache() {
		if (vanadium$updaterConfirmed) {
			return true;
		}
		if (Accessors.updaterActive && MixinHealth.isConfirmedApplied("SynchedEntityDataCustomNameMixin")) {
			vanadium$updaterConfirmed = true;
			return true;
		}
		return false;
	}

	@Inject(method = "<clinit>", at = @At("TAIL"))
	private static void vanadium$publishCustomNameAccessors(CallbackInfo ci) {
		Accessors.customName = DATA_CUSTOM_NAME;
		Accessors.customNameVisible = DATA_CUSTOM_NAME_VISIBLE;
	}

	@Override
	public void vanadium$setHasCustomName(boolean present) {
		this.vanadium$hasCustomName = present;
	}

	@Override
	public void vanadium$setCustomName(Component name) {
		this.vanadium$customName = name;
	}

	@Override
	public Component vanadium$cachedCustomName() {
		return this.vanadium$customName;
	}

	@Override
	public boolean vanadium$isCustomNameCacheActive() {
		return vanadium$canUseCache();
	}

	@Override
	public void vanadium$setCustomNameVisible(boolean visible) {
		this.vanadium$customNameVisible = visible;
	}

	@WrapMethod(method = "hasCustomName")
	private boolean vanadium$fastHasCustomName(Operation<Boolean> original) {
		return vanadium$canUseCache() ? this.vanadium$hasCustomName : original.call();
	}

	@WrapMethod(method = "isCustomNameVisible")
	private boolean vanadium$fastIsCustomNameVisible(Operation<Boolean> original) {
		return vanadium$canUseCache() ? this.vanadium$customNameVisible : original.call();
	}
}
