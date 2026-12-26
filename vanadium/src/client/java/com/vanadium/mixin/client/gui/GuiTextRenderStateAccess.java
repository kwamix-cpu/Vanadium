package com.vanadium.mixin.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GuiTextRenderState.class)
public interface GuiTextRenderStateAccess {
	@Accessor("font") Font vanadium$font();
	@Accessor("text") FormattedCharSequence vanadium$text();
	@Accessor("x") int vanadium$x();
	@Accessor("y") int vanadium$y();
	@Accessor("color") int vanadium$color();
	@Accessor("backgroundColor") int vanadium$backgroundColor();
	@Accessor("dropShadow") boolean vanadium$dropShadow();
	@Accessor("includeEmpty") boolean vanadium$includeEmpty();
	@Accessor("preparedText") Font.PreparedText vanadium$preparedText();
}
