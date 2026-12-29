package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.GuiFeatures;
import com.vanadium.render.gui.KeptText;
import com.vanadium.render.gui.WorldPreparedTextCache;
import com.vanadium.render.instancing.StillText;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.feature.TextFeatureRenderer;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

/**
 * Caches immutable {@link Font.PreparedText} instances for world-space text (entity nametags,
 * {@code TextDisplay} holograms, and signs — unified in MC 26.3's {@link TextFeatureRenderer})
 * across frames.
 */
@Mixin(TextFeatureRenderer.class)
abstract class TextFeatureRendererCacheMixin {
	@WrapOperation(
		method = "renderText",
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/Font;prepare8xTextOutline(Lnet/minecraft/util/FormattedCharSequence;FFI)Lnet/minecraft/client/gui/Font$PreparedText;")
	)
	private static Font.PreparedText vanadium$cacheOutline(Font font, FormattedCharSequence seq, float x, float y,
			int color, Operation<Font.PreparedText> original) {
		Font.PreparedText cached = WorldPreparedTextCache.lookupOutline(font, seq, x, y, color);
		if (cached != null) return cached;
		Font.PreparedText built = original.call(font, seq, x, y, color);
		KeptText kept = WorldPreparedTextCache.isDeferred() || !GuiFeatures.get().fastLtrText ? null
			: KeptText.of(seq, built, Font.DisplayMode.NORMAL);
		if (kept == null) return built;
		WorldPreparedTextCache.storeOutline(font, seq, x, y, color, kept);
		return kept;
	}

	@WrapOperation(
		method = "renderText",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/gui/Font;prepareText(Lnet/minecraft/util/FormattedCharSequence;FFIZZI)Lnet/minecraft/client/gui/Font$PreparedText;"
		)
	)
	private static Font.PreparedText vanadium$cachePreparedWorldText(
		Font font, FormattedCharSequence seq, float x, float y, int color,
		boolean dropShadow, boolean includeEmpty, int backgroundColor,
		Operation<Font.PreparedText> original,
		Font sameFont, @Coerce Object glyphs, TextFeatureRenderer.Content.Text content
	) {
		if (seq instanceof StillText.Frame still) return still;
		Font.DisplayMode mode = content.outlineColor() == 0
			? ((GlyphRendererModeAccessor) glyphs).vanadium$displayMode() : Font.DisplayMode.POLYGON_OFFSET;
		Font.PreparedText cached = WorldPreparedTextCache.lookupWorld(font, seq, x, y, color, dropShadow, backgroundColor, mode);
		if (cached != null) return cached;
		Font.PreparedText built = original.call(font, seq, x, y, color, dropShadow, includeEmpty, backgroundColor);
		KeptText kept = WorldPreparedTextCache.isDeferred() || !GuiFeatures.get().fastLtrText ? null : KeptText.of(seq, built, mode);
		if (kept == null) return built;
		WorldPreparedTextCache.storeWorld(font, seq, x, y, color, dropShadow, backgroundColor, kept);
		return kept;
	}
}
