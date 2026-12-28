package com.vanadium.mixin.common;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Caches immutable {@code Fluid.isEmpty()} on {@link FluidState} at construction time (falling back
 * lazily via {@code original.call} if companion {@link FluidAccess} is absent) and lazily caches
 * {@code isRandomlyTicking()} via a tri-state byte for full modded-fluid safety.
 */
@Mixin(FluidState.class)
abstract class FluidStateFastMixin {
	@Shadow public abstract Fluid getType();

	@Unique private byte vanadium$emptyState; // 0 = unknown, 1 = empty, -1 = non-empty
	@Unique private byte vanadium$randomTickState; // 0 = unknown, 1 = true, -1 = false

	@Inject(method = "<init>", at = @At("TAIL"))
	private void vanadium$cacheEmpty(CallbackInfo ci) {
		Fluid type = getType();
		if (type instanceof FluidAccess access) {
			this.vanadium$emptyState = (byte) (access.vanadium$isEmpty() ? 1 : -1);
		}
	}

	@WrapOperation(
		method = "isEmpty",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/Fluid;isEmpty()Z")
	)
	private boolean vanadium$fastIsEmpty(Fluid fluid, Operation<Boolean> original) {
		byte s = this.vanadium$emptyState;
		if (s != 0) {
			return s > 0;
		}
		boolean empty = original.call(fluid);
		this.vanadium$emptyState = (byte) (empty ? 1 : -1);
		return empty;
	}

	@WrapOperation(
		method = "isRandomlyTicking",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/Fluid;isRandomlyTicking()Z")
	)
	private boolean vanadium$fastIsRandomlyTicking(Fluid fluid, Operation<Boolean> original) {
		byte s = this.vanadium$randomTickState;
		if (s != 0) {
			return s > 0;
		}
		boolean ticking = original.call(fluid);
		this.vanadium$randomTickState = (byte) (ticking ? 1 : -1);
		return ticking;
	}
}
