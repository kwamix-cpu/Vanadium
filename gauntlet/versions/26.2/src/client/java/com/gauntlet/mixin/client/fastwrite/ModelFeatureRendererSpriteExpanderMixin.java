package com.gauntlet.mixin.client.fastwrite;

import com.gauntlet.render.engine.ReusableListIterators;
import com.gauntlet.render.fastwrite.FastCuboidWriter;
import com.gauntlet.render.fastwrite.ReusableSpriteExpander;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reuses a single {@link ReusableSpriteExpander} inside 26.2 {@link ModelFeatureRenderer#prepareModel}
 * for standard {@link TextureAtlasSprite} wrappers (eliminating per-model
 * {@code SpriteCoordinateExpander} allocations across chests, beds, banners, and trim layers) and
 * pools the {@code submits} iterator in {@link ModelFeatureRenderer#buildGroup}.
 */
@Mixin(ModelFeatureRenderer.class)
abstract class ModelFeatureRendererSpriteExpanderMixin {
	@Unique
	private final ReusableSpriteExpander gauntlet$spriteExpander = new ReusableSpriteExpander();

	@Redirect(
		method = "prepareModel",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;wrap(Lcom/mojang/blaze3d/vertex/VertexConsumer;)Lcom/mojang/blaze3d/vertex/VertexConsumer;"
		)
	)
	private VertexConsumer gauntlet$reuseSpriteExpander(TextureAtlasSprite sprite, VertexConsumer consumer) {
		if (sprite.getClass() == TextureAtlasSprite.class && FastCuboidWriter.isOnRenderThread()) {
			return this.gauntlet$spriteExpander.bind(consumer, sprite);
		}
		return sprite.wrap(consumer);
	}

	@Redirect(
		method = "buildGroup",
		at = @At(value = "INVOKE", target = "Ljava/util/List;iterator()Ljava/util/Iterator;")
	)
	@SuppressWarnings({"rawtypes", "unchecked"})
	private static Iterator gauntlet$reuseSubmitsIterator(List submits) {
		return ReusableListIterators.acquire(submits);
	}

	@Inject(method = "buildGroup", at = @At("RETURN"))
	private void gauntlet$clearSpriteExpander(CallbackInfo ci) {
		this.gauntlet$spriteExpander.clear();
	}
}
