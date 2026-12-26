package com.gauntlet.mixin.client.culling;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.culling.DrawDistanceLimits;
import com.gauntlet.render.culling.EntityExtractPassCache;
import com.gauntlet.render.culling.EntityOcclusionManager;
import com.gauntlet.render.culling.RenderStatePool;
import com.gauntlet.visuals.DynamicLightTracker;
import com.gauntlet.visuals.HeldWorldLightTracker;
import com.gauntlet.visuals.VisualsRuntime;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelExtractor.class)
public abstract class LevelExtractorCullingMixin {
    @Shadow @Final private LevelRenderer levelRenderer;
    @Unique private Frustum gauntlet$particleFrustum;

    @Redirect(
        method = "extract",
        at = @At(
            value = "NEW",
            target = "(Lnet/minecraft/client/renderer/culling/Frustum;)Lnet/minecraft/client/renderer/culling/Frustum;"
        )
    )
    private Frustum gauntlet$reuseParticleFrustum(Frustum source) {
        Frustum reused = this.gauntlet$particleFrustum;
        if (reused == null) {
            reused = new Frustum(source);
            this.gauntlet$particleFrustum = reused;
        } else {
            reused.set(source);
        }
        return reused;
    }

    @Inject(method = "extract", at = @At("HEAD"))
    private void gauntlet$begin(DeltaTracker tracker, Camera camera, float partialTick, CallbackInfo ci) {
        float heldTick = partialTick;
        if (tracker != null) {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc != null && mc.level != null && mc.player != null
                    && !mc.level.tickRateManager().isEntityFrozen(mc.player)) {
                heldTick = tracker.getGameTimeDeltaPartialTick(true);
            }
        }
        EntityOcclusionManager.beginFrame(camera, camera.getCullFrustum());
        var at = camera.position();
        long now = EntityOcclusionManager.frameTimeNs();
        VisualsRuntime.tickFrame(now);
        HeldWorldLightTracker.sampleForFrame(at, heldTick, EntityOcclusionManager.currentFrameId());
        DynamicLightTracker.tickFrame(net.minecraft.client.Minecraft.getInstance().level, now);
        DrawDistanceLimits.beginFrame(GauntletCommon.config(), at.x, at.y, at.z);
    }
    @Inject(method = "extract", at = @At("RETURN"))
    private void gauntlet$end(CallbackInfo ci) {
        RenderStatePool.endAllExtract();
        if (this.levelRenderer.entityRenderDispatcher() instanceof EntityExtractPassCache passCache) {
            passCache.gauntlet$endExtractPass();
        }
        int sections = GauntletCommon.config().diagnosticsHudOverlay
            ? ((LevelExtractor) (Object) this).countRenderedSections() : 0;
        EntityOcclusionManager.endFrame(sections);
    }
    @Inject(method = "extractVisibleEntities", at = @At("HEAD"))
    private void gauntlet$beginEntityExtractPass(Camera camera, Frustum frustum, DeltaTracker tracker,
                                                 LevelRenderState state, CallbackInfo ci) {
        RenderStatePool.beginEntityExtract();
        if (GauntletCommon.config().entityRendererDirectCache
            && this.levelRenderer.entityRenderDispatcher() instanceof EntityExtractPassCache passCache) {
            passCache.gauntlet$beginExtractPass();
        }
    }
    @Inject(method = "extractVisibleEntities", at = @At("RETURN"))
    private void gauntlet$endEntityExtractPass(CallbackInfo ci) {
        RenderStatePool.endEntityExtract();
        if (this.levelRenderer.entityRenderDispatcher() instanceof EntityExtractPassCache passCache) {
            passCache.gauntlet$endExtractPass();
        }
    }
    @Inject(method = "extractVisibleBlockEntities", at = @At("HEAD"))
    private void gauntlet$beginBeExtractPass(CallbackInfo ci) {
        RenderStatePool.beginBlockEntityExtract();
    }
    @Inject(method = "extractVisibleBlockEntities", at = @At("RETURN"))
    private void gauntlet$endBeExtractPass(CallbackInfo ci) {
        RenderStatePool.endBlockEntityExtract();
    }
    @Inject(method = "setLevel", at = @At("HEAD"))
    private void gauntlet$world(ClientLevel level, CallbackInfo ci) {
        RenderStatePool.endAllExtract();
        if (this.levelRenderer.entityRenderDispatcher() instanceof EntityExtractPassCache passCache) {
            passCache.gauntlet$endExtractPass();
        }
        EntityOcclusionManager.reset(level);
    }
}
