package com.vanadium.mixin.client.visuals;

import com.vanadium.core.visuals.SmoothLightmapMath;
import com.vanadium.visuals.SmoothLightmapAccess;
import com.vanadium.visuals.SmoothWaterVisionAccess;
import com.vanadium.visuals.VisualsRuntime;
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

	@Unique private float vanadium$lastPartialTick = Float.NaN;

	@Override
	public void vanadium$prepareSmoothExtract(float partialTick) {
		if (this.needsUpdate || partialTick != this.vanadium$lastPartialTick) {
			this.needsUpdate = true;
			this.vanadium$lastPartialTick = partialTick;
		}
	}

	@WrapOperation(
		method = "extract",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/player/LocalPlayer;getWaterVision()F"
		)
	)
	private float vanadium$smoothWaterVisionForLightmap(
		LocalPlayer player,
		Operation<Float> original,
		@Local(argsOnly = true) float partialTick
	) {
		if (VisualsRuntime.smoothLightmap() && player instanceof SmoothWaterVisionAccess smooth) {
			return smooth.vanadium$smoothWaterVision(partialTick);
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
	private float vanadium$forwardDarknessPulsePhase(float partialTick) {
		if (!VisualsRuntime.smoothLightmap()) {
			return partialTick;
		}
		return SmoothLightmapMath.darknessPulseArg(partialTick);
	}
}
