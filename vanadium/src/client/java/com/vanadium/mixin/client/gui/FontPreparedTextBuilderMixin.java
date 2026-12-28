package com.vanadium.mixin.client.gui;

import com.vanadium.core.gui.TextDecorationRunMerger;
import com.vanadium.mixin.ClientMixinIntrospection;
import com.vanadium.render.gui.GuiFeatures;
import com.vanadium.render.gui.PreparedTextCacheable;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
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
	@Unique private TextDecorationRunMerger vanadium$strikethrough;
	@Unique private TextDecorationRunMerger vanadium$underline;
	@Unique private TextRenderable vanadium$lastStrikethrough;
	@Unique private TextRenderable vanadium$lastUnderline;
	@Unique private boolean vanadium$hasObfuscated;
	@Unique private EffectGlyph vanadium$bgGlyph;
	@Unique private TextRenderable vanadium$bgEffect;
	@Unique private float vanadium$bgMinX;
	@Unique private float vanadium$bgMinY;
	@Unique private float vanadium$bgMaxX;
	@Unique private float vanadium$bgMaxY;
	@Unique private int vanadium$bgColor;
	@Unique private static volatile int vanadium$bakedSheetClean = -1;

	@Unique
	private static boolean vanadium$canCacheEffect(EffectGlyph glyph) {
		if (glyph == null || glyph.getClass() != BakedSheetGlyph.class) {
			return false;
		}
		int clean = vanadium$bakedSheetClean;
		if (clean < 0) {
			clean = ClientMixinIntrospection.hasForeignMethodHooks(BakedSheetGlyph.class) ? 0 : 1;
			vanadium$bakedSheetClean = clean;
		}
		return clean == 1;
	}

	// Pass-through @ModifyVariable instead of @Inject: runs on every glyph, and an @Inject on this
	// boolean method allocated a CallbackInfoReturnable per glyph. Descriptor is identical in 26.2 and 26.3.
	@ModifyVariable(method = ACCEPT, at = @At("HEAD"), argsOnly = true)
	private Style vanadium$trackObfuscated(Style style) {
		if (style.isObfuscated()) {
			vanadium$hasObfuscated = true;
		}
		return style;
	}

	@Override
	public boolean vanadium$isCacheable() {
		return !vanadium$hasObfuscated;
	}

	@WrapOperation(
		method = "<init>(Lnet/minecraft/client/gui/Font;FFIIZZ)V",
		at = @At(value = "NEW", target = "()Ljava/util/ArrayList;")
	)
	private ArrayList<?> vanadium$presizeGlyphList(Operation<ArrayList<?>> original) {
		return new ArrayList<>(32);
	}

	@WrapOperation(
		method = "visit(Lnet/minecraft/client/gui/Font$GlyphVisitor;)V",
		at = @At(value = "INVOKE", target = CREATE_EFFECT)
	)
	private TextRenderable vanadium$cacheBackgroundEffect(
		EffectGlyph glyph, float minX, float minY, float maxX, float maxY, float depth,
		int color, int shadowColor, float shadowOffset, Operation<TextRenderable> original
	) {
		if (depth == -0.01f && shadowColor == 0 && shadowOffset == 0.0f && vanadium$canCacheEffect(glyph)) {
			TextRenderable cached = vanadium$bgEffect;
			if (cached != null && vanadium$bgGlyph == glyph
					&& vanadium$bgMinX == minX && vanadium$bgMinY == minY
					&& vanadium$bgMaxX == maxX && vanadium$bgMaxY == maxY
					&& vanadium$bgColor == color) {
				return cached;
			}
			TextRenderable created = original.call(glyph, minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset);
			if (created instanceof Record) {
				vanadium$bgGlyph = glyph;
				vanadium$bgEffect = created;
				vanadium$bgMinX = minX;
				vanadium$bgMinY = minY;
				vanadium$bgMaxX = maxX;
				vanadium$bgMaxY = maxY;
				vanadium$bgColor = color;
			}
			return created;
		}
		return original.call(glyph, minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset);
	}

	@WrapOperation(method = ACCEPT, at = @At(value = "INVOKE", target = CREATE_EFFECT, ordinal = 0))
	private TextRenderable vanadium$mergeStrikethrough(
		EffectGlyph glyph, float minX, float minY, float maxX, float maxY, float depth,
		int color, int shadowColor, float shadowOffset, Operation<TextRenderable> original
	) {
		if (!GuiFeatures.get().mergeTextDecorations) {
			return original.call(glyph, minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset);
		}
		TextDecorationRunMerger merger = vanadium$strikethrough;
		if (merger == null) {
			merger = vanadium$strikethrough = new TextDecorationRunMerger();
		}
		TextRenderable effect = vanadium$decorate(merger, vanadium$lastStrikethrough, glyph,
			minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset, original);
		vanadium$lastStrikethrough = effect;
		return effect;
	}

	@WrapOperation(method = ACCEPT, at = @At(value = "INVOKE", target = CREATE_EFFECT, ordinal = 1))
	private TextRenderable vanadium$mergeUnderline(
		EffectGlyph glyph, float minX, float minY, float maxX, float maxY, float depth,
		int color, int shadowColor, float shadowOffset, Operation<TextRenderable> original
	) {
		if (!GuiFeatures.get().mergeTextDecorations) {
			return original.call(glyph, minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset);
		}
		TextDecorationRunMerger merger = vanadium$underline;
		if (merger == null) {
			merger = vanadium$underline = new TextDecorationRunMerger();
		}
		TextRenderable effect = vanadium$decorate(merger, vanadium$lastUnderline, glyph,
			minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset, original);
		vanadium$lastUnderline = effect;
		return effect;
	}

	@Unique
	private TextRenderable vanadium$decorate(
		TextDecorationRunMerger merger, TextRenderable previous, EffectGlyph glyph,
		float minX, float minY, float maxX, float maxY, float depth,
		int color, int shadowColor, float shadowOffset, Operation<TextRenderable> original
	) {
		if (merger.extendOrStart(minX, minY, maxX, maxY, depth, color, shadowColor, shadowOffset)) {
			int index = vanadium$indexOfIdentity(previous);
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
	private int vanadium$indexOfIdentity(TextRenderable target) {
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
