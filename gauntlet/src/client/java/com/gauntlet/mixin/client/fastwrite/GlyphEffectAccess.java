package com.gauntlet.mixin.client.fastwrite;

import com.gauntlet.render.fastwrite.GlyphGeometry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.gui.font.glyphs.BakedSheetGlyph$EffectInstance")
public interface GlyphEffectAccess extends GlyphGeometry.Effect {
	@Accessor("x0") float gauntlet$x0();
	@Accessor("x1") float gauntlet$x1();
	@Accessor("y0") float gauntlet$y0();
	@Accessor("y1") float gauntlet$y1();
}
