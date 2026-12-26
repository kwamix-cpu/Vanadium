package com.vanadium.mixin.client.fastwrite;

import com.vanadium.render.fastwrite.GlyphGeometry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.gui.font.glyphs.BakedSheetGlyph$EffectInstance")
public interface GlyphEffectAccess extends GlyphGeometry.Effect {
	@Accessor("x0") float vanadium$x0();
	@Accessor("x1") float vanadium$x1();
	@Accessor("y0") float vanadium$y0();
	@Accessor("y1") float vanadium$y1();
}
