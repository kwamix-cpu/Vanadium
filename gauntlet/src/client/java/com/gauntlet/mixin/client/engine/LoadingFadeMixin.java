package com.gauntlet.mixin.client.engine;

import com.gauntlet.GauntletCommon;
import net.minecraft.client.gui.screens.LoadingOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(LoadingOverlay.class)
abstract class LoadingFadeMixin {
    @ModifyConstant(method = "extractRenderState", constant = @Constant(floatValue = 1000f))
    private float gauntlet$fadeOutDuration(float duration) {
        return GauntletCommon.config().loadingNonBlockingReload ? 75f : duration;
    }
}
