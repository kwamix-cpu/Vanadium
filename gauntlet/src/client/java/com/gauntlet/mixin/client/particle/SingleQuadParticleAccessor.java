package com.gauntlet.mixin.client.particle;

import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(SingleQuadParticle.class)
public interface SingleQuadParticleAccessor {
    @Invoker("getLayer") SingleQuadParticle.Layer gauntlet$layer();
    @Invoker("getU0") float gauntlet$u0();
    @Invoker("getU1") float gauntlet$u1();
    @Invoker("getV0") float gauntlet$v0();
    @Invoker("getV1") float gauntlet$v1();
    @Accessor("sprite") TextureAtlasSprite gauntlet$sprite();
    @Accessor("quadSize") float gauntlet$quadSize();
    @Accessor("rCol") float gauntlet$rCol();
    @Accessor("gCol") float gauntlet$gCol();
    @Accessor("bCol") float gauntlet$bCol();
    @Accessor("alpha") float gauntlet$alpha();
    @Accessor("roll") float gauntlet$roll();
    @Accessor("oRoll") float gauntlet$oRoll();
}
