package com.gauntlet.mixin.client.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Particle.class)
public interface ParticleAccessor {
    @Accessor("level") ClientLevel gauntlet$level();
    @Accessor("x") double gauntlet$x();
    @Accessor("y") double gauntlet$y();
    @Accessor("z") double gauntlet$z();
    @Accessor("xo") double gauntlet$xo();
    @Accessor("yo") double gauntlet$yo();
    @Accessor("zo") double gauntlet$zo();
    @Accessor("age") int gauntlet$age();
    @Accessor("lifetime") int gauntlet$lifetime();
    @Invoker("getLightCoords") int gauntlet$lightCoords(float partialTick);
}
