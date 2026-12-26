package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.tutorial.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Tutorial.class)
abstract class TutorialIdleMixin {
    @Shadow @Final private Minecraft minecraft;
    @Shadow private TutorialStepInstance instance;

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void vanadium$skipCompleted(CallbackInfo ci) {
        if (instance != null && instance.getClass() == CompletedTutorialStepInstance.class
                && minecraft.level != null && !minecraft.isDemo() && VanadiumCommon.config().engineIdleShortCircuits) ci.cancel();
    }
}
