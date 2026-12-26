package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import com.vanadium.engine.client.LightmapInputs;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Lightmap.class)
abstract class LightmapMixin {
    @Unique private final LightmapInputs vanadium$inputs = new LightmapInputs();

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/profiling/Profiler;get()Lnet/minecraft/util/profiling/ProfilerFiller;"), cancellable = true)
    private void vanadium$reuseTexture(LightmapRenderState state, CallbackInfo ci) {
        if (!VanadiumCommon.config().engineLightmapCaching) vanadium$inputs.invalidate();
        else if (vanadium$inputs.matches(state)) ci.cancel();
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void vanadium$recordUpload(LightmapRenderState state, CallbackInfo ci) {
        if (VanadiumCommon.config().engineLightmapCaching) vanadium$inputs.capture(state);
    }
}
