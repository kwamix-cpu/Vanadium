package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.debug.DebugRenderer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DebugRenderer.class)
abstract class DebugRendererIdleMixin {
    @Shadow @Final private List<?> renderers;
    @Shadow private long lastDebugEntriesVersion;

    @Inject(method = "emitGizmos", at = @At("HEAD"), cancellable = true)
    private void vanadium$skipEmpty(CallbackInfo ci) {
        if (VanadiumCommon.config().engineIdleShortCircuits && renderers.isEmpty()
                && Minecraft.getInstance().debugEntries.getCurrentlyEnabledVersion() == lastDebugEntriesVersion) ci.cancel();
    }
}
