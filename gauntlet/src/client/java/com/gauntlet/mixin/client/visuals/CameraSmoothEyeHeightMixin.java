package com.gauntlet.mixin.client.visuals;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.visuals.CameraTransition;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Only replace the rendered eye height. Vanilla retains its own tick state. */
@Mixin(Camera.class)
public abstract class CameraSmoothEyeHeightMixin {
	@Shadow private Entity entity;

	@Unique private final CameraTransition gauntlet$eye = new CameraTransition();

	@ModifyExpressionValue(
		method = "alignWithEntity",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/util/Mth;lerp(FFF)F")
	)
	private float gauntlet$smoothEyeHeight(float original, @Local(argsOnly = true) float partialTick) {
		if (!GauntletCommon.config().visualSmoothEyeHeight || entity == null) {
			gauntlet$eye.reset();
			return original;
		}
		return gauntlet$eye.sample(System.identityHashCode(entity), entity.tickCount, partialTick,
			entity.getEyeHeight(), Minecraft.getInstance().isPaused());
	}
}
