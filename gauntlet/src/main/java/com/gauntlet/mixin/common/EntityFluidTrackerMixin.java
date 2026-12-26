package com.gauntlet.mixin.common;

import com.gauntlet.engine.common.FluidTrackerAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(targets = "net.minecraft.world.entity.EntityFluidInteraction$Tracker")
abstract class EntityFluidTrackerMixin implements FluidTrackerAccess {
	@Shadow private double height;
	@Shadow private boolean eyesInside;
	@Shadow public abstract void reset();

	@Override
	public double gauntlet$height() {
		return this.height;
	}

	@Override
	public void gauntlet$setHeight(double height) {
		this.height = height;
	}

	@Override
	public void gauntlet$setEyesInside(boolean eyesInside) {
		this.eyesInside = eyesInside;
	}

	@Override
	public void gauntlet$reset() {
		this.reset();
	}
}
