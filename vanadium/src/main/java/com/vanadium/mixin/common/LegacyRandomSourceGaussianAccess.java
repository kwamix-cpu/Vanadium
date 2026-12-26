package com.vanadium.mixin.common;

import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.MarsagliaPolarGaussian;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets the client give its own random sources a faster normal distribution. */
@Mixin(LegacyRandomSource.class)
public interface LegacyRandomSourceGaussianAccess {
	@Mutable
	@Accessor("gaussianSource")
	void vanadium$setGaussianSource(MarsagliaPolarGaussian source);
}
