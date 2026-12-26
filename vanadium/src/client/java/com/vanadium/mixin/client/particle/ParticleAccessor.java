package com.vanadium.mixin.client.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Particle.class)
public interface ParticleAccessor {
    @Accessor("level") ClientLevel vanadium$level();
    @Accessor("x") double vanadium$x();
    @Accessor("y") double vanadium$y();
    @Accessor("z") double vanadium$z();
    @Accessor("xo") double vanadium$xo();
    @Accessor("yo") double vanadium$yo();
    @Accessor("zo") double vanadium$zo();
    @Accessor("age") int vanadium$age();
    @Accessor("lifetime") int vanadium$lifetime();
    @Invoker("getLightCoords") int vanadium$lightCoords(float partialTick);
}
