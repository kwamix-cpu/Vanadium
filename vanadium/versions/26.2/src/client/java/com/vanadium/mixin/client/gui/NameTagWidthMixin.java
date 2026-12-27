package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.KeptNames;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Measures a name tag once instead of every frame (see {@link KeptNames}). */
@Mixin(SubmitNodeCollection.class)
abstract class NameTagWidthMixin {
	@WrapOperation(
		method = "submitNameTag",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Font;width(Lnet/minecraft/network/chat/FormattedText;)I")
	)
	private int vanadium$keepWidth(Font font, FormattedText text, Operation<Integer> original) {
		return text instanceof Component name ? KeptNames.width(font, name) : original.call(font, text);
	}
}
