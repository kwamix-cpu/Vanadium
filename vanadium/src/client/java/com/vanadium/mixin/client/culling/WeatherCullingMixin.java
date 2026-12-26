package com.vanadium.mixin.client.culling;

import com.vanadium.render.culling.BlockStateCullingManager;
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
    private boolean vanadium$column(List columns, Object column, Operation<Boolean> original) {
        WeatherColumnAccessor c = (WeatherColumnAccessor) column;
        return !BlockStateCullingManager.weatherHidden(c.vanadium$x(), c.vanadium$bottom(), c.vanadium$top(), c.vanadium$z()) && original.call(columns, column);
    }
}
