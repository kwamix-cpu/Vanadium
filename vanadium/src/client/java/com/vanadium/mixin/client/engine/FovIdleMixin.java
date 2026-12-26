package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractClientPlayer.class)
abstract class FovIdleMixin {
    @Inject(method = "getFieldOfViewModifier", at = @At("HEAD"), cancellable = true)
    private void vanadium$fixedFov(boolean firstPerson, float effectScale, CallbackInfoReturnable<Float> ci) {
        if (effectScale == 0 && VanadiumCommon.config().engineIdleShortCircuits) {
            var player = (AbstractClientPlayer) (Object) this;
            // Vanilla's scope zoom is independent of the effects slider.
            if (!firstPerson || !player.isScoping()) ci.setReturnValue(1f);
        }
    }
}
