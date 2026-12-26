package com.vanadium.mixin.client.culling;

import com.vanadium.render.culling.FastShadowCache;
import net.minecraft.client.multiplayer.ClientChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Invalidates {@link FastShadowCache} whenever the client chunk view window moves, resizes, or drops
 * a chunk so shadow geometry/brightness caches never replay stale data after a chunk leaves view.
 */
@Mixin(ClientChunkCache.class)
public abstract class ClientChunkCacheShadowEpochMixin {
    @Inject(method = {"updateViewCenter", "updateViewRadius", "drop"}, at = @At("TAIL"))
    private void vanadium$invalidateShadowOnChunkViewChange(CallbackInfo ci) {
        FastShadowCache.bumpTerrainEpoch();
        FastShadowCache.bumpLightEpoch();
    }
}
