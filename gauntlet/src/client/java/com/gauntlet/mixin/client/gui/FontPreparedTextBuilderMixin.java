package com.gauntlet.mixin.client.gui;

import com.gauntlet.core.gui.TextDecorationRunMerger;
import com.gauntlet.render.gui.GuiFeatures;
import com.gauntlet.render.gui.PreparedTextCacheable;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.EffectGlyph;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.ArrayList;
import java.util.List;

/**
 * Vanilla emits one underline/strikethrough quad per glyph. Contiguous quads with identical attributes are
 * collapsed into one quad that replaces the previous one in the effect list. Also pre-sizes the glyph
 * list to 32 entries to avoid repeated {@code ArrayList.grow} reallocations on normal HUD/chat lines.
 */
@Mixin(targets = "net.minecraft.client.gui.Font$PreparedTextBuilder")
abstract class FontPreparedTextBuilderMixin implements PreparedTextCacheable {
	private static final String ACCEPT = "accept(ILnet/minecraft/network/chat/Style;Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;)Z";
	private static final String CREATE_EFFECT = "Lnet/minecraft/client/gui/font/glyphs/EffectGlyph;createEffect(FFFFFIIF)Lnet/minecraft/client/gui/font/TextRenderable;";

	@Shadow private List<TextRenderable> effects;

	// created on the first decorated glyph: most text lines (HUD lines, tooltips) have no decoration at all
	@Unique private TextDecorationRunMerger gauntlet$strikethrough;
	@Unique private TextDecorationRunMerger gauntlet$underline;
	@Unique private TextRenderable gauntlet$lastStrikethrough;
	@Unique private TextRenderable gauntlet$lastUnderline;
	@Unique private boolean gauntlet$hasObfuscated;

	// Pass-through @ModifyVariable instead of @Inject: runs on every glyph, and an @Inject on this
	// boolean method allocated a CallbackInfoReturnable per glyph. Descriptor is identical in 26.2 and 26.3.
	@ModifyVariable(method = ACCEPT, at = @At("HEAD"), argsOnly = true)
	private Style gauntlet$trackObfuscated(Style style) {
		if (style.isObfuscated()) {
			gauntlet$hasObfuscated = true;
		}
		return style;
	}

	@Override
	public boolean gauntlet$isCacheable() {
		return !gauntlet$hasObfuscated;
	}

	@WrapOperation(
		method = "<init>(Lnet/minecraft/client/gui/Font;FFIIZZ)V",
		at = @At(value = "NEW", target = "()Ljava/util/ArrayList;")
	)
	private ArrayList<?> gauntlet$presizeGlyphList(Operation<ArrayList<?>> original) {
		return new ArrayList<>(32);
	}

	@WrapOperation(method = ACCEPT, at = @At(value = "INVOKE", target = CREATE_EFFECT, ordinal = 0))
	private TextRenderable gauntlet$mergeStrikethrough(
		EffectGlyph glyph, float minX, float minY, float maxX, float maxY, float depth,
		int color, int shadowColor, float shadowOffset, Operation<TextRenderable> original
	) {
		if (!GuiFeatures.get().mergeTextDecorations) {
			return original.call(glyph, minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset);
		}
		TextDecorationRunMerger merger = gauntlet$strikethrough;
		if (merger == null) {
			merger = gauntlet$strikethrough = new TextDecorationRunMerger();
		}
		TextRenderable effect = gauntlet$decorate(merger, gauntlet$lastStrikethrough, glyph,
			minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset, original);
		gauntlet$lastStrikethrough = effect;
		return effect;
	}

	@WrapOperation(method = ACCEPT, at = @At(value = "INVOKE", target = CREATE_EFFECT, ordinal = 1))
	private TextRenderable gauntlet$mergeUnderline(
		EffectGlyph glyph, float minX, float minY, float maxX, float maxY, float depth,
		int color, int shadowColor, float shadowOffset, Operation<TextRenderable> original
	) {
		if (!GuiFeatures.get().mergeTextDecorations) {
			return original.call(glyph, minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset);
		}
		TextDecorationRunMerger merger = gauntlet$underline;
		if (merger == null) {
			merger = gauntlet$underline = new TextDecorationRunMerger();
		}
		TextRenderable effect = gauntlet$decorate(merger, gauntlet$lastUnderline, glyph,
			minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset, original);
		gauntlet$lastUnderline = effect;
		return effect;
	}

	@Unique
	private TextRenderable gauntlet$decorate(
		TextDecorationRunMerger merger, TextRenderable previous, EffectGlyph glyph,
		float minX, float minY, float maxX, float maxY, float depth,
		int color, int shadowColor, float shadowOffset, Operation<TextRenderable> original
	) {
		if (merger.extendOrStart(minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset)) {
			int index = gauntlet$indexOfIdentity(previous);
			if (index >= 0) {
				effects.remove(index);
				TextRenderable merged = original.call(glyph, merger.minX(), merger.minY(), merger.maxX(), merger.maxY(),
					merger.depth(), merger.color(), merger.shadowColor(), merger.shadowOffset());
				if (merged == null) {
					// An inner wrap (e.g. Aurora's FontDecorationMergeMixin) deferred this span.
					merger.reset();
				}
				return merged;
			}
			// previous quad is gone (effects discarded): restart the run from this quad alone
			merger.reset();
			merger.extendOrStart(minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset);
		}
		TextRenderable result = original.call(glyph, minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset);
		if (result == null) {
			merger.reset();
		}
		return result;
	}

	@Unique
	private int gauntlet$indexOfIdentity(TextRenderable target) {
		List<TextRenderable> list = effects;
		if (list == null || target == null) {
			return -1;
		}
		for (int i = list.size() - 1; i >= 0; i--) {
			if (list.get(i) == target) {
				return i;
			}
		}
		return -1;
	}
}
