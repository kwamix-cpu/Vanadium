package com.gauntlet.mixin.client.visuals;

import com.gauntlet.core.visuals.SmoothLightmapMath;
import com.gauntlet.visuals.SmoothLightmapAccess;
import com.gauntlet.visuals.SmoothWaterVisionAccess;
import com.gauntlet.visuals.VisualsRuntime;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Re-arms {@code needsUpdate} as {@code partialTick} advances so sky/dawn/dusk transitions,
 * Warden darkness pulses, night-vision fades, and underwater Conduit Power vision glide smoothly
 * at 80 Hz instead of stepping at 20 Hz, while keeping subtle random {@code blockLightFlicker}
 * at its 20 Hz tick cadence so {@code LightmapMixin} can skip 75% of redundant GPU lightmap
 * passes during steady daylight gameplay.
 */
@Mixin(LightmapRenderStateExtractor.class)
public abstract class LightmapExtractorSmoothingMixin implements SmoothLightmapAccess {
	@Shadow private boolean needsUpdate;

	@Unique private float gauntlet$lastPartialTick = Float.NaN;

	@Override
	public void gauntlet$prepareSmoothExtract(float partialTick) {
		if (this.needsUpdate || partialTick != this.gauntlet$lastPartialTick) {
			this.needsUpdate = true;
			this.gauntlet$lastPartialTick = partialTick;
		}
	}

	@WrapOperation(
		method = "extract",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/player/LocalPlayer;getWaterVision()F"
		)
	)
	private float gauntlet$smoothWaterVisionForLightmap(
		LocalPlayer player,
		Operation<Float> original,
		@Local(argsOnly = true) float partialTick
	) {
		if (VisualsRuntime.smoothLightmap() && player instanceof SmoothWaterVisionAccess smooth) {
			return smooth.gauntlet$smoothWaterVision(partialTick);
		}
		return original.call(player);
	}

	@ModifyArg(
		method = "extract",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/LightmapRenderStateExtractor;calculateDarknessScale(Lnet/minecraft/world/entity/LivingEntity;FF)F"
		),
		index = 2
	)
	private float gauntlet$forwardDarknessPulsePhase(float partialTick) {
		if (!VisualsRuntime.smoothLightmap()) {
			return partialTick;
		}
		return SmoothLightmapMath.darknessPulseArg(partialTick);
	}
}
