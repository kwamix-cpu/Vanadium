package com.vanadium.mixin.client.visuals;

import com.vanadium.core.visuals.SmoothLightmapMath;
import com.vanadium.visuals.SmoothLightmapAccess;
import com.vanadium.visuals.VisualsRuntime;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Feeds live {@code partialTick} into {@link LightmapRenderStateExtractor#extract} instead of
 * vanilla's hardcoded {@code 1.0f} so lightmap transitions glide at full refresh rate.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererSmoothLightmapMixin {
	@Shadow @Final private Minecraft minecraft;

	@WrapOperation(
		method = "extract",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/LightmapRenderStateExtractor;extract(Lnet/minecraft/client/renderer/state/LightmapRenderState;F)V"
		)
	)
	private void vanadium$extractSmoothLightmap(
		LightmapRenderStateExtractor extractor,
		LightmapRenderState state,
		float vanillaPartialTick,
		Operation<Void> original,
		@Local(argsOnly = true) DeltaTracker deltaTracker
	) {
		if (VisualsRuntime.smoothLightmap()
			&& this.minecraft.level != null
			&& this.minecraft.player != null
			&& extractor instanceof SmoothLightmapAccess access) {
			float pt = SmoothLightmapMath.quantizePartialTick(deltaTracker.getGameTimeDeltaPartialTick(false));
			access.vanadium$prepareSmoothExtract(pt);
			original.call(extractor, state, pt);
			return;
		}
		original.call(extractor, state, vanillaPartialTick);
	}
}
