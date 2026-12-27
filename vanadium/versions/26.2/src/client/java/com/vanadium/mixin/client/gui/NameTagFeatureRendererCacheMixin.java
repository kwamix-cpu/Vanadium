package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.KeptNames;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.feature.NameTagFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Draws the name tags that {@link KeptNames} laid out before. */
@Mixin(NameTagFeatureRenderer.class)
abstract class NameTagFeatureRendererCacheMixin {
	@WrapOperation(
		method = "buildGroup",
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/feature/NameTagFeatureRenderer;prepareText(Lnet/minecraft/client/gui/Font;Lnet/minecraft/client/renderer/feature/NameTagFeatureRenderer$Submit;)Lnet/minecraft/client/gui/Font$PreparedText;")
	)
	private Font.PreparedText vanadium$keepName(Font font, NameTagFeatureRenderer.Submit name, Operation<Font.PreparedText> original) {
		Font.PreparedText kept = KeptNames.prepare(font, name.text(), name.x(), name.y(), name.color(), name.backgroundColor(), name.displayMode());
		return kept != null ? kept : original.call(font, name);
	}
}
