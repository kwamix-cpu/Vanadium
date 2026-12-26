package com.gauntlet.mixin.client.ui;

import com.gauntlet.ui.GauntletSettingsScreen;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds an "Gauntlet..." button to vanilla Video Settings for the cases where it still shows (a
 * subclass, or another mod's replacement falling back to it). Opened from the Gauntlet screen's
 * vanilla link, the button is skipped because Done already returns there.
 */
@Mixin(VideoSettingsScreen.class)
public abstract class VideoSettingsScreenMixin extends OptionsSubScreen {
	protected VideoSettingsScreenMixin(Screen lastScreen, Options options, Component title) {
		super(lastScreen, options, title);
	}

	@Inject(method = "addOptions", at = @At("TAIL"))
	private void gauntlet$addSettingsEntry(CallbackInfo ci) {
		if (this.lastScreen instanceof GauntletSettingsScreen) {
			return;
		}
		this.list.addBig(Button.builder(
			Component.translatable("gauntlet.settings.open"),
			button -> this.minecraft.gui.setScreen(new GauntletSettingsScreen(this))
		).width(Button.BIG_WIDTH).build());
	}
}
