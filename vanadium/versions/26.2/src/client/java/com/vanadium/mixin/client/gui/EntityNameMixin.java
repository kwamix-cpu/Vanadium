package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.KeptNames;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Asks an entity for its name about once a tick instead of every frame (see {@link KeptNames}). */
@Mixin(EntityRenderer.class)
abstract class EntityNameMixin {
	@WrapOperation(
		method = "getNameTag",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getDisplayName()Lnet/minecraft/network/chat/Component;")
	)
	private Component vanadium$keepDisplayName(Entity entity, Operation<Component> original) {
		return KeptNames.displayName(entity, original);
	}
}
