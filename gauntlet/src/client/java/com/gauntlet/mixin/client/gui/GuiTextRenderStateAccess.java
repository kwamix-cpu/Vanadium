package com.gauntlet.mixin.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GuiTextRenderState.class)
public interface GuiTextRenderStateAccess {
	@Accessor("font") Font gauntlet$font();
	@Accessor("text") FormattedCharSequence gauntlet$text();
	@Accessor("x") int gauntlet$x();
	@Accessor("y") int gauntlet$y();
	@Accessor("color") int gauntlet$color();
	@Accessor("backgroundColor") int gauntlet$backgroundColor();
	@Accessor("dropShadow") boolean gauntlet$dropShadow();
	@Accessor("includeEmpty") boolean gauntlet$includeEmpty();
	@Accessor("preparedText") Font.PreparedText gauntlet$preparedText();
}
