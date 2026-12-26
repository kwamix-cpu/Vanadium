package com.gauntlet.mixin.common;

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

	@Unique private boolean gauntlet$empty;
	@Unique private byte gauntlet$randomTickState; // 0 = unknown, 1 = true, -1 = false

	@Inject(method = "<init>", at = @At("TAIL"))
	private void gauntlet$cacheEmpty(CallbackInfo ci) {
		this.gauntlet$empty = ((FluidAccess) getType()).gauntlet$isEmpty();
	}

	/**
	 * @author Gauntlet
	 * @reason Direct cached boolean load instead of checkcast + virtual Fluid.isEmpty() dispatch.
	 */
	@Overwrite
	public boolean isEmpty() {
		return this.gauntlet$empty;
	}

	/**
	 * @author Gauntlet
	 * @reason Cached tri-state field load for FluidState.isRandomlyTicking().
	 */
	@Overwrite
	public boolean isRandomlyTicking() {
		byte s = this.gauntlet$randomTickState;
		if (s != 0) {
			return s > 0;
		}
		boolean ticking = ((FluidAccess) this.getType()).gauntlet$isRandomlyTicking();
		this.gauntlet$randomTickState = (byte) (ticking ? 1 : -1);
		return ticking;
	}
}
