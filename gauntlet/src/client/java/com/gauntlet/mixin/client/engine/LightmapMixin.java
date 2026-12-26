package com.gauntlet.mixin.client.engine;

import com.gauntlet.GauntletCommon;
import com.gauntlet.engine.client.LightmapInputs;
import net.minecraft.client.renderer.Lightmap;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Lightmap.class)
abstract class LightmapMixin {
    @Unique private final LightmapInputs gauntlet$inputs = new LightmapInputs();

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/profiling/Profiler;get()Lnet/minecraft/util/profiling/ProfilerFiller;"), cancellable = true)
    private void gauntlet$reuseTexture(LightmapRenderState state, CallbackInfo ci) {
        if (!GauntletCommon.config().engineLightmapCaching) gauntlet$inputs.invalidate();
        else if (gauntlet$inputs.matches(state)) ci.cancel();
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void gauntlet$recordUpload(LightmapRenderState state, CallbackInfo ci) {
        if (GauntletCommon.config().engineLightmapCaching) gauntlet$inputs.capture(state);
    }
}
