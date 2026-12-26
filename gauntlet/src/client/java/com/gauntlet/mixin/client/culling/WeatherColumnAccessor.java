package com.gauntlet.mixin.client.culling;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.renderer.WeatherEffectRenderer$ColumnInstance")
public interface WeatherColumnAccessor {
    @Accessor("x") int gauntlet$x();
    @Accessor("z") int gauntlet$z();
    @Accessor("bottomY") int gauntlet$bottom();
    @Accessor("topY") int gauntlet$top();
}
