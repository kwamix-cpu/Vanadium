package com.vanadium.mixin.client.culling;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.culling.DrawDistanceLimits;
import com.vanadium.render.culling.EntityOcclusionManager;
import com.vanadium.visuals.VisualsRuntime;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** One frame of the culling and draw distance checks. */
@Mixin(LevelRenderer.class)
abstract class LevelExtractorCullingMixin {
	@Shadow public abstract int countRenderedSections();

	@Inject(method = "extractLevel", at = @At("HEAD"))
	private void vanadium$begin(DeltaTracker tracker, Camera camera, float partialTick, CallbackInfo ci) {
		vanadium$beginFrame(camera, camera.getCullFrustum());
	}

	@Inject(method = "extractLevel", at = @At("RETURN"))
	private void vanadium$end(CallbackInfo ci) {
		EntityOcclusionManager.endFrame(VanadiumCommon.config().diagnosticsHudOverlay ? this.countRenderedSections() : 0);
	}

	@Unique
	private static void vanadium$beginFrame(Camera camera, Frustum frustum) {
		EntityOcclusionManager.beginFrame(camera, frustum);
		var at = camera.position();
		DrawDistanceLimits.beginFrame(VanadiumCommon.config(), at.x, at.y, at.z);
		VisualsRuntime.tickFrame(EntityOcclusionManager.frameTimeNs());
	}

	@Inject(method = "setLevel", at = @At("HEAD"))
	private void vanadium$world(ClientLevel level, CallbackInfo ci) {
		EntityOcclusionManager.reset(level);
	}
}
