package com.vanadium.mixin.client.fastwrite;

import com.vanadium.render.fastwrite.GlyphGeometry;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BakedSheetGlyph.class)
public interface BakedSheetGlyphAccess extends GlyphGeometry {
	@Accessor("u0") float vanadium$u0();
	@Accessor("u1") float vanadium$u1();
	@Accessor("v0") float vanadium$v0();
	@Accessor("v1") float vanadium$v1();
	@Accessor("left") float vanadium$left();
	@Accessor("right") float vanadium$right();
	@Accessor("up") float vanadium$up();
	@Accessor("down") float vanadium$down();
}
