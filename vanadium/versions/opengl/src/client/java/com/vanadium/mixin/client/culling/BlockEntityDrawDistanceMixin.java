package com.vanadium.mixin.client.culling;

import com.vanadium.render.culling.DrawDistanceLimits;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BlockEntityRenderDispatcher.class)
abstract class BlockEntityDrawDistanceMixin {
	@ModifyExpressionValue(
		method = "tryExtractRenderState",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderDispatcher;getRenderer(Lnet/minecraft/world/level/block/entity/BlockEntity;)Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;"
		)
	)
	private BlockEntityRenderer<?, ?> vanadium$inReach(BlockEntityRenderer<?, ?> renderer, @Local(argsOnly = true) BlockEntity entity) {
		return renderer != null && DrawDistanceLimits.hides(entity) && !renderer.shouldRenderOffScreen() ? null : renderer;
	}
}
