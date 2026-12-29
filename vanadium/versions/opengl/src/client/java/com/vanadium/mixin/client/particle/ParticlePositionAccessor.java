package com.vanadium.mixin.client.particle;

import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Particle.class)
public interface ParticlePositionAccessor {
	@Accessor("x") double vanadium$x();
	@Accessor("y") double vanadium$y();
	@Accessor("z") double vanadium$z();
}
