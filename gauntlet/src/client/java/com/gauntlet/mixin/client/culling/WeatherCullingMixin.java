package com.gauntlet.mixin.client.culling;

import com.gauntlet.render.culling.BlockStateCullingManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(WeatherEffectRenderer.class)
public abstract class WeatherCullingMixin {
    @SuppressWarnings({"rawtypes"})
    @WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE", target = "Ljava/util/List;add(Ljava/lang/Object;)Z"))
    private boolean gauntlet$column(List columns, Object column, Operation<Boolean> original) {
        WeatherColumnAccessor c = (WeatherColumnAccessor) column;
        return !BlockStateCullingManager.weatherHidden(c.gauntlet$x(), c.gauntlet$bottom(), c.gauntlet$top(), c.gauntlet$z()) && original.call(columns, column);
    }
}
