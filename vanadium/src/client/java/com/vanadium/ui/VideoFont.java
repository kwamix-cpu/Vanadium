package com.vanadium.ui;

import com.vanadium.VanadiumClient;
import com.vanadium.mixin.client.ui.FontProviderAccessor;
import com.vanadium.render.gui.GuiRetainedFrameInvalidator;
import com.vanadium.render.gui.WorldPreparedTextCache;
import com.mojang.blaze3d.font.GlyphBitmap;
import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.font.GlyphProvider;
import com.mojang.blaze3d.font.UnbakedGlyph;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.CodepointMap;
import net.minecraft.client.gui.font.GlyphStitcher;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.EffectGlyph;
import net.minecraft.client.gui.font.providers.TrueTypeGlyphProviderDefinition;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;

/** The game's own font for text, plus the icon face, rasterized at its final framebuffer size. */
final class VideoFont implements Font.Provider, UnbakedGlyph.Stitcher {
	private static Font.Provider sharedDelegate;
	private static VideoFont sharedVideo;
	private static Font sharedFont;

	private final Font.Provider delegate;
	private final GlyphStitcher atlas;
	private final Map<Object, Ink> measurements = new HashMap<>();
	private Face icons;
	private int scale;
	private Language language;
	private ResourceManager resources;

	private VideoFont(Font.Provider delegate) {
		this.delegate = delegate;
		atlas = new GlyphStitcher(Minecraft.getInstance().getTextureManager(),
			Identifier.fromNamespaceAndPath("vanadium", "settings_glyphs"));
	}

	static Font create(Font original) {
		if (!(original instanceof FontProviderAccessor accessor)) return original;
		Font.Provider provider = accessor.vanadium$provider();
		if (sharedFont != null && sharedDelegate == provider) {
			return sharedFont;
		}
		if (sharedVideo != null) {
			sharedVideo.close();
		}
		sharedDelegate = provider;
		sharedVideo = new VideoFont(provider);
		sharedFont = new Font(sharedVideo);
		return sharedFont;
	}

	static void refresh(Font font) {
		if (font instanceof FontProviderAccessor accessor && accessor.vanadium$provider() instanceof VideoFont video) {
			Minecraft mc = Minecraft.getInstance();
			int scale = VideoSurface.unit();
			Language lang = Language.getInstance();
			ResourceManager rm = mc.getResourceManager();
			if (scale == video.scale && video.language == lang && video.resources == rm) return;
			video.close();
			video.scale = scale;
			video.language = lang;
			video.resources = rm;
			video.icons = video.load("settings-icons.ttf", 12, 3);
		}
	}

	static void release(Font font) {
		// Retain the shared settings font atlas across opens so reopening never re-parses the icon file
		// or invalidates world text caches. Scale, language, or resource-pack changes rebuild in refresh().
		if (font instanceof FontProviderAccessor accessor && accessor.vanadium$provider() instanceof VideoFont video && video != sharedVideo) {
			video.close();
		}
	}

	private void close() {
		if (scale == 0) return;
		WorldPreparedTextCache.invalidate();
		GuiRetainedFrameInvalidator.bump();
		measurements.clear();
		atlas.reset();
		if (icons != null) icons.provider.close();
		icons = null;
		scale = 0;
	}

	/** Center visible ink instead of rounded advances. Keep one baseline across all text labels. */
	static void centered(GuiGraphicsExtractor g, Font font, String text, int x, int y, int w, int h, int color) {
		centered(g, font, text, null, x, y, w, h, color);
	}

	static void centered(GuiGraphicsExtractor g, Font font, Component component, int x, int y, int w, int h, int color) {
		centered(g, font, null, component, x, y, w, h, color);
	}

	private static void centered(GuiGraphicsExtractor g, Font font, String text, Component component, int x, int y, int w, int h, int color) {
		Object label = component == null ? text : component;
		int ty = UiTheme.centerY(font, y, h);
		float offsetX;
		float offsetY = 0;
		if (font instanceof FontProviderAccessor accessor && accessor.vanadium$provider() instanceof VideoFont video && video.scale > 0) {
			Ink ink = video.measurements.get(label);
			if (ink == null) {
				ink = new Ink();
				var prepared = component == null
					? font.prepareText(text, 0, 0, -1, false, 0)
					: font.prepareText(component.getVisualOrderText(), 0, 0, -1, false, false, 0);
				prepared.visit(ink);
				if (video.measurements.size() >= 512) video.measurements.clear();
				video.measurements.put(label, ink);
			}
			if (ink.right <= ink.left) return;
			offsetX = video.snap((w - ink.left - ink.right) / 2);
			if (component != null && RailIcons.FACE.equals(component.getStyle().getFont())) {
				offsetY = video.snap(y - ty + (h - ink.top - ink.bottom) / 2);
			}
		} else {
			offsetX = (w - (component == null ? font.width(text) : font.width(component))) / 2;
		}
		g.pose().pushMatrix();
		g.pose().translate(offsetX, offsetY);
		if (component == null) g.text(font, text, x, ty, color, true);
		else g.text(font, component, x, ty, color, !RailIcons.FACE.equals(component.getStyle().getFont()));
		g.pose().popMatrix();
	}

	/** Three quarters is only readable from two screen pixels per unit up. */
	static float smallScale() {
		return VideoSurface.unit() < 2 ? 1 : .75f;
	}

	/** Section names and small print: the same letters at three quarters size, without a shadow. */
	static void small(GuiGraphicsExtractor g, Font font, String text, int x, int y, int color) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(smallScale(), smallScale());
		g.text(font, text, 0, 0, color, false);
		g.pose().popMatrix();
	}

	static int smallWidth(Font font, String text) {
		return Math.round(font.width(text) * smallScale());
	}

	private float snap(float units) {
		return Math.round(units * scale) / (float) scale;
	}

	private static final class Ink implements Font.GlyphVisitor {
		float left = Float.POSITIVE_INFINITY, right = Float.NEGATIVE_INFINITY;
		float top = Float.POSITIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;

		@Override
		public void acceptGlyph(TextRenderable.Styled glyph) {
			left = Math.min(left, glyph.left());
			right = Math.max(right, glyph.right());
			top = Math.min(top, glyph.top());
			bottom = Math.max(bottom, glyph.bottom());
		}
	}

	private Face load(String file, int size, float shift) {
		var definition = new TrueTypeGlyphProviderDefinition(Identifier.fromNamespaceAndPath("vanadium", file),
			size, scale, new TrueTypeGlyphProviderDefinition.Shift(0, shift), "");
		try {
			return new Face(definition.unpack().left().orElseThrow().load(Minecraft.getInstance().getResourceManager()));
		} catch (IOException | RuntimeException e) {
			VanadiumClient.LOGGER.warn("Could not load settings font {}", file, e);
			return null;
		}
	}

	@Override
	public GlyphSource glyphs(FontDescription font) {
		if (RailIcons.FACE.equals(font) && icons != null) return icons;
		return delegate.glyphs(font);
	}

	@Override
	public EffectGlyph effect() {
		return delegate.effect();
	}

	@Override
	public BakedGlyph stitch(GlyphInfo info, GlyphBitmap bitmap) {
		return atlas.stitch(info, bitmap);
	}

	@Override
	public BakedGlyph getMissing() {
		return delegate.glyphs(FontDescription.DEFAULT).getGlyph(0xfffd);
	}

	private final class Face implements GlyphSource {
		final GlyphProvider provider;
		final CodepointMap<BakedGlyph> cache = new CodepointMap<>(BakedGlyph[]::new, BakedGlyph[][]::new);
		final IntFunction<BakedGlyph> bake = this::bake;

		Face(GlyphProvider provider) {
			this.provider = provider;
		}

		private BakedGlyph bake(int codepoint) {
			var glyph = provider.getGlyph(codepoint);
			return glyph == null ? delegate.glyphs(FontDescription.DEFAULT).getGlyph(codepoint) : glyph.bake(VideoFont.this);
		}

		@Override
		public BakedGlyph getGlyph(int codepoint) {
			return cache.computeIfAbsent(codepoint, bake);
		}

		@Override
		public BakedGlyph getRandomGlyph(RandomSource random, int codepoint) {
			return delegate.glyphs(FontDescription.DEFAULT).getRandomGlyph(random, codepoint);
		}
	}
}
