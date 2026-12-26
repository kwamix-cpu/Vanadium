package com.gauntlet.mixin.client.fastwrite;

import com.gauntlet.render.fastwrite.GlyphGeometry;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BakedSheetGlyph.class)
public interface BakedSheetGlyphAccess extends GlyphGeometry {
	@Accessor("u0") float gauntlet$u0();
	@Accessor("u1") float gauntlet$u1();
	@Accessor("v0") float gauntlet$v0();
	@Accessor("v1") float gauntlet$v1();
	@Accessor("left") float gauntlet$left();
	@Accessor("right") float gauntlet$right();
	@Accessor("up") float gauntlet$up();
	@Accessor("down") float gauntlet$down();
}
