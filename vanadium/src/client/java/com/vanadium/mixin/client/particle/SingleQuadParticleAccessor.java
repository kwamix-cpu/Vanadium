package com.vanadium.mixin.client.particle;

import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(SingleQuadParticle.class)
public interface SingleQuadParticleAccessor {
    @Invoker("getLayer") SingleQuadParticle.Layer vanadium$layer();
    @Invoker("getU0") float vanadium$u0();
    @Invoker("getU1") float vanadium$u1();
    @Invoker("getV0") float vanadium$v0();
    @Invoker("getV1") float vanadium$v1();
    @Accessor("sprite") TextureAtlasSprite vanadium$sprite();
    @Accessor("quadSize") float vanadium$quadSize();
    @Accessor("rCol") float vanadium$rCol();
    @Accessor("gCol") float vanadium$gCol();
    @Accessor("bCol") float vanadium$bCol();
    @Accessor("alpha") float vanadium$alpha();
    @Accessor("roll") float vanadium$roll();
    @Accessor("oRoll") float vanadium$oRoll();
}
