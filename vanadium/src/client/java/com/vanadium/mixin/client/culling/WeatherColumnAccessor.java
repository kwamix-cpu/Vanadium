package com.vanadium.mixin.client.culling;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.renderer.WeatherEffectRenderer$ColumnInstance")
public interface WeatherColumnAccessor {
    @Accessor("x") int vanadium$x();
    @Accessor("z") int vanadium$z();
    @Accessor("bottomY") int vanadium$bottom();
    @Accessor("topY") int vanadium$top();
}
