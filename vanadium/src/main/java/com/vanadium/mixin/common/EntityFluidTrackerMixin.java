package com.vanadium.mixin.common;

import com.vanadium.engine.common.FluidTrackerAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(targets = "net.minecraft.world.entity.EntityFluidInteraction$Tracker")
abstract class EntityFluidTrackerMixin implements FluidTrackerAccess {
	@Shadow private double height;
	@Shadow private boolean eyesInside;
	@Shadow public abstract void reset();

	@Override
	public double vanadium$height() {
		return this.height;
	}

	@Override
	public void vanadium$setHeight(double height) {
		this.height = height;
	}

	@Override
	public void vanadium$setEyesInside(boolean eyesInside) {
		this.eyesInside = eyesInside;
	}

	@Override
	public void vanadium$reset() {
		this.reset();
	}
}
