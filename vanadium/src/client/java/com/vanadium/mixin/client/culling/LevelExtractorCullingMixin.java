package com.vanadium.mixin.client.culling;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.culling.DrawDistanceLimits;
import com.vanadium.render.culling.EntityExtractPassCache;
import com.vanadium.render.culling.EntityOcclusionManager;
import com.vanadium.render.culling.RenderStatePool;
import com.vanadium.visuals.DynamicLightTracker;
import com.vanadium.visuals.HeldWorldLightTracker;
import com.vanadium.visuals.VisualsRuntime;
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
    @Unique private Frustum vanadium$particleFrustum;

    @Redirect(
        method = "extract",
        at = @At(
            value = "NEW",
            target = "(Lnet/minecraft/client/renderer/culling/Frustum;)Lnet/minecraft/client/renderer/culling/Frustum;"
        )
    )
    private Frustum vanadium$reuseParticleFrustum(Frustum source) {
        Frustum reused = this.vanadium$particleFrustum;
        if (reused == null) {
            reused = new Frustum(source);
            this.vanadium$particleFrustum = reused;
        } else {
            reused.set(source);
        }
        return reused;
    }

    @Inject(method = "extract", at = @At("HEAD"))
    private void vanadium$begin(DeltaTracker tracker, Camera camera, float partialTick, CallbackInfo ci) {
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
        DrawDistanceLimits.beginFrame(VanadiumCommon.config(), at.x, at.y, at.z);
    }
    @Inject(method = "extract", at = @At("RETURN"))
    private void vanadium$end(CallbackInfo ci) {
        RenderStatePool.endAllExtract();
        if (this.levelRenderer.entityRenderDispatcher() instanceof EntityExtractPassCache passCache) {
            passCache.vanadium$endExtractPass();
        }
        int sections = VanadiumCommon.config().diagnosticsHudOverlay
            ? ((LevelExtractor) (Object) this).countRenderedSections() : 0;
        EntityOcclusionManager.endFrame(sections);
    }
    @Inject(method = "extractVisibleEntities", at = @At("HEAD"))
    private void vanadium$beginEntityExtractPass(Camera camera, Frustum frustum, DeltaTracker tracker,
                                                 LevelRenderState state, CallbackInfo ci) {
        RenderStatePool.beginEntityExtract();
        if (VanadiumCommon.config().entityRendererDirectCache
            && this.levelRenderer.entityRenderDispatcher() instanceof EntityExtractPassCache passCache) {
            passCache.vanadium$beginExtractPass();
        }
    }
    @Inject(method = "extractVisibleEntities", at = @At("RETURN"))
    private void vanadium$endEntityExtractPass(CallbackInfo ci) {
        RenderStatePool.endEntityExtract();
        if (this.levelRenderer.entityRenderDispatcher() instanceof EntityExtractPassCache passCache) {
            passCache.vanadium$endExtractPass();
        }
    }
    @Inject(method = "extractVisibleBlockEntities", at = @At("HEAD"))
    private void vanadium$beginBeExtractPass(CallbackInfo ci) {
        RenderStatePool.beginBlockEntityExtract();
    }
    @Inject(method = "extractVisibleBlockEntities", at = @At("RETURN"))
    private void vanadium$endBeExtractPass(CallbackInfo ci) {
        RenderStatePool.endBlockEntityExtract();
    }
    @Inject(method = "setLevel", at = @At("HEAD"))
    private void vanadium$world(ClientLevel level, CallbackInfo ci) {
        RenderStatePool.endAllExtract();
        if (this.levelRenderer.entityRenderDispatcher() instanceof EntityExtractPassCache passCache) {
            passCache.vanadium$endExtractPass();
        }
        EntityOcclusionManager.reset(level);
    }
}
