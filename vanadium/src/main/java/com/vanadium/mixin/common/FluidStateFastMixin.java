package com.vanadium.mixin.common;

import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Caches immutable {@code Fluid.isEmpty()} on {@link FluidState} at construction time (and lazily
 * caches {@code isRandomlyTicking()} via a tri-state byte for full modded-fluid safety), replacing
 * virtual {@code getType().isEmpty()} dispatch with a 1-cycle field read across worldgen, meshing,
 * lighting, and fluid ticking.
 */
@Mixin(FluidState.class)
abstract class FluidStateFastMixin {
	@Shadow public abstract Fluid getType();

	@Unique private boolean vanadium$empty;
	@Unique private byte vanadium$randomTickState; // 0 = unknown, 1 = true, -1 = false

	@Inject(method = "<init>", at = @At("TAIL"))
	private void vanadium$cacheEmpty(CallbackInfo ci) {
		this.vanadium$empty = ((FluidAccess) getType()).vanadium$isEmpty();
	}

	/**
	 * @author Vanadium
	 * @reason Direct cached boolean load instead of checkcast + virtual Fluid.isEmpty() dispatch.
	 */
	@Overwrite
	public boolean isEmpty() {
		return this.vanadium$empty;
	}

	/**
	 * @author Vanadium
	 * @reason Cached tri-state field load for FluidState.isRandomlyTicking().
	 */
	@Overwrite
	public boolean isRandomlyTicking() {
		byte s = this.vanadium$randomTickState;
		if (s != 0) {
			return s > 0;
		}
		boolean ticking = ((FluidAccess) this.getType()).vanadium$isRandomlyTicking();
		this.vanadium$randomTickState = (byte) (ticking ? 1 : -1);
		return ticking;
	}
}
