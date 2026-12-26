package com.gauntlet.mixin.client.engine;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.engine.FastGizmoCollector;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.gizmos.SimpleGizmoCollector;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips allocating two {@code DrawableGizmoPrimitives} (10 {@code ArrayList}s) and a new
 * {@code FinalizedGizmos} every frame when no gizmos are active and {@code finalizedGizmos} is
 * already empty (~107 MB saved on the render thread per 45s benchmark).
 */
@Mixin(LevelRenderer.class)
abstract class LevelRendererGizmoFastMixin {
    @Shadow @Final private SimpleGizmoCollector renderThreadGizmos;
    @Unique private boolean gauntlet$lastGizmosEmpty = true;

    @Inject(method = "finalizeGizmoCollection", at = @At("HEAD"), cancellable = true)
    private void gauntlet$skipEmptyFinalize(CallbackInfo ci) {
        if (!GauntletCommon.config().engineIdleShortCircuits) {
            gauntlet$lastGizmosEmpty = false;
            return;
        }
        boolean empty = this.renderThreadGizmos instanceof FastGizmoCollector fast && fast.gauntlet$isEmpty();
        if (empty && gauntlet$lastGizmosEmpty) {
            ci.cancel();
            return;
        }
        gauntlet$lastGizmosEmpty = empty;
    }
}
