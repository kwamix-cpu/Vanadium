package com.gauntlet.mixin.client.fastwrite;

import com.gauntlet.render.fastwrite.FastGlyphWriter;
import com.gauntlet.render.fastwrite.GlyphGeometry;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BakedSheetGlyph.class)
abstract class BakedSheetGlyphFastWriteMixin {
	@Inject(method = "render(ZFFFLorg/joml/Matrix4fc;Lcom/mojang/blaze3d/vertex/VertexConsumer;IZI)V",
		at = @At("HEAD"), cancellable = true)
	private void gauntlet$writeGlyph(boolean italic, float x, float y, float z, Matrix4fc matrix, VertexConsumer consumer,
			int color, boolean bold, int light, CallbackInfo ci) {
		if (this instanceof GlyphGeometry glyph
				&& FastGlyphWriter.writeGlyph(consumer, matrix, italic, bold, x, y, z,
					glyph.gauntlet$left(), glyph.gauntlet$right(), glyph.gauntlet$up(), glyph.gauntlet$down(),
					glyph.gauntlet$u0(), glyph.gauntlet$u1(), glyph.gauntlet$v0(), glyph.gauntlet$v1(), color, light)) {
			ci.cancel();
		}
	}

	@Inject(method = "buildEffect", at = @At("HEAD"), cancellable = true)
	private void gauntlet$writeEffect(@Coerce Object effect, float offset, float depth, int color, VertexConsumer consumer,
			int light, Matrix4fc matrix, CallbackInfo ci) {
		if (this instanceof GlyphGeometry glyph && effect instanceof GlyphGeometry.Effect bounds
				&& FastGlyphWriter.writeEffect(consumer, matrix, offset, depth,
					bounds.gauntlet$x0(), bounds.gauntlet$y0(), bounds.gauntlet$x1(), bounds.gauntlet$y1(),
					glyph.gauntlet$u0(), glyph.gauntlet$u1(), glyph.gauntlet$v0(), glyph.gauntlet$v1(), color, light)) {
			ci.cancel();
		}
	}
}
