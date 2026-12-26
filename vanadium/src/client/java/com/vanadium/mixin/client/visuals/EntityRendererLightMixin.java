package com.vanadium.mixin.client.visuals;

import com.vanadium.render.culling.EntityOcclusionManager;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.visuals.DynamicLightTracker;
import com.vanadium.visuals.EntitySmoothLightAccess;
import com.vanadium.visuals.VisualsRuntime;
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
	private int vanadium$dynamicLight(int base, @Local(argsOnly = true) Entity entity, @Local(argsOnly = true) float partialTick) {
		int light = base;
		if (VisualsRuntime.smoothEntityLighting() && entity instanceof EntitySmoothLightAccess access) {
			light = access.vanadium$smoothLight(
				light,
				VanadiumPacerRuntime.visualClockNs(EntityOcclusionManager.frameTimeNs()),
				entity.getX(), entity.getY(), entity.getZ(),
				System.identityHashCode(entity.level())
			);
		}
		return DynamicLightTracker.apply(entity, light, partialTick);
	}
}
