package com.vanadium.mixin.client.engine;

import com.vanadium.engine.client.LightmapInputs;
import net.minecraft.client.renderer.ShaderManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShaderManager.class)
abstract class LightmapShaderReloadMixin {
    @Inject(method = "apply(Lnet/minecraft/client/renderer/ShaderManager$Configs;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V", at = @At("RETURN"))
    private void vanadium$invalidateLightmap(CallbackInfo ci) {
        // Also expire captures made before a temporary config toggle.
        LightmapInputs.shadersReloaded();
    }
}
