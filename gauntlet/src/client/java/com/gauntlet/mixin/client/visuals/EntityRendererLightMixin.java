package com.gauntlet.mixin.client.visuals;

import com.gauntlet.render.culling.EntityOcclusionManager;
import com.gauntlet.render.pacing.GauntletPacerRuntime;
import com.gauntlet.visuals.DynamicLightTracker;
import com.gauntlet.visuals.EntitySmoothLightAccess;
import com.gauntlet.visuals.VisualsRuntime;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Every entity, held item, and first-person hand resolves its light through this method
 * (EntityRenderDispatcher delegates here), so one hook covers all of them without allocating a
 * {@code CallbackInfoReturnable}. Applies optional temporal light smoothing first, then dynamic
 * and held world lights on top.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererLightMixin {
	@ModifyReturnValue(method = "getPackedLightCoords", at = @At("RETURN"))
	private int gauntlet$dynamicLight(int base, @Local(argsOnly = true) Entity entity, @Local(argsOnly = true) float partialTick) {
		int light = base;
		if (VisualsRuntime.smoothEntityLighting() && entity instanceof EntitySmoothLightAccess access) {
			light = access.gauntlet$smoothLight(
				light,
				GauntletPacerRuntime.visualClockNs(EntityOcclusionManager.frameTimeNs()),
				entity.getX(), entity.getY(), entity.getZ(),
				System.identityHashCode(entity.level())
			);
		}
		return DynamicLightTracker.apply(entity, light, partialTick);
	}
}
