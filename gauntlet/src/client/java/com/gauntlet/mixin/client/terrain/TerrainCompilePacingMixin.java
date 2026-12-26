package com.gauntlet.mixin.client.terrain;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.terrain.TerrainUploadQueue;
import com.gauntlet.render.pacing.GauntletPacerRuntime;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.state.level.SectionUpdateRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Prevents synchronous render-thread chunk rebuild storms under vanilla's default
 * {@code PrioritizeChunkUpdates.NEARBY}. Non-player updates (flowing water/lava, redstone, crop
 * ticks, light propagation) offload to chunk builder workers instead of stalling the render thread,
 * while player block edits compile synchronously within a refresh-aware per-frame guard (always at
 * least the first one). Mining at a section corner dirties up to 8 sections; compiling them all in
 * the same frame avoids 1-3 frames of see-through void holes, and non-player streaming cannot
 * exhaust the player guard.
 */
@Mixin(LevelRenderer.class)
abstract class TerrainCompilePacingMixin {
    // Fallback window for when the frame pacing runtime mixins fail to apply entirely and
    // frameSequence never advances (it advances once per frame unconditionally when they do):
    // one sync-compile guard per >= 3 ms instead of per call, so multiple compileSections
    // invocations within one frame can no longer each spend a fresh synchronous budget.
    @Unique private static final long GAUNTLET_MIN_WINDOW_NS = 3_000_000L;
    @Unique private int gauntlet$syncCompilesThisFrame;
    @Unique private long gauntlet$compileStartNs;
    // -1 sentinel so the very first call always stamps (frameSequence could legitimately be 0,
    // and System.nanoTime() origins are arbitrary signed values).
    @Unique private long gauntlet$stampFrame = -1L;
    @Unique private long gauntlet$stampNs;

    @Inject(method = "compileSections", at = @At("HEAD"))
    private void gauntlet$resetSyncCompileBudget(CallbackInfo ci) {
        long frame = GauntletPacerRuntime.budget().frameSequence();
        long now = System.nanoTime();
        if (frame != gauntlet$stampFrame || (frame == 0 && now - gauntlet$stampNs >= GAUNTLET_MIN_WINDOW_NS)) {
            gauntlet$stampFrame = frame;
            gauntlet$stampNs = now;
            gauntlet$syncCompilesThisFrame = 0;
            gauntlet$compileStartNs = now;
        }
    }

    @WrapOperation(
        method = "compileSections",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSection;compileSync(Lnet/minecraft/client/renderer/chunk/RenderSectionRegion;)V"
        )
    )
    private void gauntlet$paceSyncCompile(
        SectionRenderDispatcher.RenderSection section,
        RenderSectionRegion region,
        Operation<Void> original,
        @Local SectionUpdateRenderState updateState
    ) {
        if (!GauntletCommon.config().framePacerAdaptiveUploadBudget) {
            original.call(section, region);
            return;
        }
        if (!updateState.playerChanged()) {
            section.compileAsync(region);
            return;
        }
        long now = System.nanoTime();
        TerrainUploadQueue.edited(section.getSectionNode(), now);
        // Player edits bypass the shared streaming budget (non-player streaming can exhaust it)
        // and are bounded only by their own per-frame guard.
        if (gauntlet$syncCompilesThisFrame == 0 || GauntletPacerRuntime.budget().allowAdditionalSyncCompile(gauntlet$compileStartNs, now)) {
            gauntlet$syncCompilesThisFrame++;
            original.call(section, region);
            // Still record the work so later streaming stages see this frame's real cost.
            GauntletPacerRuntime.budget().recordStreamingWork(now, System.nanoTime());
        } else {
            section.compileAsync(region);
        }
    }
}
