package com.vanadium.mixin.client.gui;

import net.minecraft.client.gui.Font;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** How the text that is drawn right now is seen, for example through walls. */
@Mixin(targets = "net.minecraft.client.renderer.feature.TextFeatureRenderer$GlyphRenderer")
public interface GlyphRendererModeAccessor {
	@Accessor("displayMode")
	Font.DisplayMode vanadium$displayMode();
}
