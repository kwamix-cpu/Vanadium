package com.gauntlet.mixin.client.terrain;

import com.gauntlet.render.terrain.ExternalSpriteUseHook;
import com.gauntlet.render.terrain.VisibleSpriteTracker;
import net.minecraft.client.renderer.feature.BlockModelFeatureRenderer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Stamps animated sprites of block models rendered as features (falling blocks, displays, carried blocks). */
@Mixin(BlockModelFeatureRenderer.class)
public abstract class TerrainBlockModelFeatureSpriteUseMixin implements ExternalSpriteUseHook {
	@ModifyArg(
		method = "putQuad",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexConsumer;putBakedQuad(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;Lnet/minecraft/client/resources/model/geometry/BakedQuad;Lcom/mojang/blaze3d/vertex/QuadInstance;)V"),
		index = 1
	)
	private static BakedQuad gauntlet$markBlockModelSprite(BakedQuad quad) {
		VisibleSpriteTracker.markExternal(quad);
		return quad;
	}
}
