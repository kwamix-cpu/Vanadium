package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.KeptNames;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/** Looks about once a tick whether a named mob is called Dinnerbone, instead of every frame. */
@Mixin(LivingEntityRenderer.class)
abstract class UpsideDownNameMixin {
	@WrapMethod(method = "isEntityUpsideDown(Lnet/minecraft/world/entity/LivingEntity;)Z")
	private boolean vanadium$keepUpsideDown(LivingEntity mob, Operation<Boolean> original) {
		Boolean kept = KeptNames.upsideDown(mob);
		if (kept != null) return kept;
		boolean answer = original.call(mob);
		KeptNames.upsideDown(mob, answer);
		return answer;
	}
}
