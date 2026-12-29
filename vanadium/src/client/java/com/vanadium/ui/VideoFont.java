package com.vanadium.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.resources.ResourceManager;

import java.util.HashMap;
import java.util.Map;

/** Places the game's own font on whole screen pixels of the menu, which has its own scale. */
final class VideoFont {
	private static final Map<Object, Ink> MEASURED = new HashMap<>();
	private static int scale;
	private static Language language;
	private static ResourceManager resources;

	private VideoFont() {}

	/** Forgets measured texts once the scale, the language or a resource pack changed. */
	static void refresh() {
		int unit = VideoSurface.unit();
		Language lang = Language.getInstance();
		ResourceManager rm = Minecraft.getInstance().getResourceManager();
		if (unit == scale && language == lang && resources == rm) return;
		MEASURED.clear();
		scale = unit;
		language = lang;
		resources = rm;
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
		if (scale > 0) {
			Ink ink = MEASURED.get(label);
			if (ink == null) {
				ink = new Ink();
				var prepared = component == null
					? font.prepareText(text, 0, 0, -1, false, 0)
					: font.prepareText(component.getVisualOrderText(), 0, 0, -1, false, false, 0);
				prepared.visit(ink);
				if (MEASURED.size() >= 512) MEASURED.clear();
				MEASURED.put(label, ink);
			}
			if (ink.right <= ink.left) return;
			offsetX = snap((w - ink.left - ink.right) / 2);
		} else {
			offsetX = (w - (component == null ? font.width(text) : font.width(component))) / 2;
		}
		g.pose().pushMatrix();
		g.pose().translate(offsetX, 0);
		if (component == null) g.text(font, text, x, ty, color, true);
		else g.text(font, component, x, ty, color, true);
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

	private static float snap(float units) {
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
}
