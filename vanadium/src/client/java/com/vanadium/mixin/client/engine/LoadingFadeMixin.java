package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import net.minecraft.client.gui.screens.LoadingOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(LoadingOverlay.class)
abstract class LoadingFadeMixin {
    @ModifyConstant(method = "extractRenderState", constant = @Constant(floatValue = 1000f))
    private float vanadium$fadeOutDuration(float duration) {
        return VanadiumCommon.config().loadingNonBlockingReload ? 75f : duration;
    }
}
