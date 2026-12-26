package com.vanadium.mixin.client.ui;

import com.vanadium.ui.VanadiumSettingsScreen;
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
 * Adds an "Vanadium..." button to vanilla Video Settings for the cases where it still shows (a
 * subclass, or another mod's replacement falling back to it). Opened from the Vanadium screen's
 * vanilla link, the button is skipped because Done already returns there.
 */
@Mixin(VideoSettingsScreen.class)
public abstract class VideoSettingsScreenMixin extends OptionsSubScreen {
	protected VideoSettingsScreenMixin(Screen lastScreen, Options options, Component title) {
		super(lastScreen, options, title);
	}

	@Inject(method = "addOptions", at = @At("TAIL"))
	private void vanadium$addSettingsEntry(CallbackInfo ci) {
		if (this.lastScreen instanceof VanadiumSettingsScreen) {
			return;
		}
		this.list.addBig(Button.builder(
			Component.translatable("vanadium.settings.open"),
			button -> this.minecraft.gui.setScreen(new VanadiumSettingsScreen(this))
		).width(Button.BIG_WIDTH).build());
	}
}
