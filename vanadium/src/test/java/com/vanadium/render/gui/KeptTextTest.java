package com.vanadium.render.gui;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.vanadium.platform.WorldTextRenderable;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KeptTextTest {
	private static final FormattedCharSequence PLAIN = sink -> sink.accept(0, Style.EMPTY, 'a');

	private record Text(boolean cacheable) implements Font.PreparedText, PreparedTextCacheable {
		@Override public boolean vanadium$isCacheable() { return cacheable; }
		@Override public ScreenRectangle bounds() { return null; }
		@Override public void visit(Font.GlyphVisitor visitor) {}
	}

	@Test
	void changingOrUnknownTextIsNotKept() {
		FormattedCharSequence scrambled = sink -> sink.accept(0, Style.EMPTY.withObfuscated(true), 'a');
		assertNull(KeptText.of(scrambled, new Text(true), Font.DisplayMode.NORMAL));
		assertNull(KeptText.of(PLAIN, new Text(false), Font.DisplayMode.NORMAL));
		assertNull(KeptText.of(PLAIN, new Font.PreparedText() {
			@Override public ScreenRectangle bounds() { return null; }
			@Override public void visit(Font.GlyphVisitor visitor) {}
		}, Font.DisplayMode.NORMAL));
	}

	@Test
	void keptTextOnlyFitsTheModeItWasMadeFor() {
		KeptText kept = KeptText.of(PLAIN, new Text(true), Font.DisplayMode.NORMAL);
		assertNotNull(kept);
		assertTrue(kept.fits(Font.DisplayMode.NORMAL));
		assertFalse(kept.fits(Font.DisplayMode.SEE_THROUGH));
	}

	/** Writes one line per corner, so two ways of drawing can be compared. */
	private static final class Sheet implements VertexConsumer {
		private final List<String> corners = new ArrayList<>();

		private Sheet add(String text) {
			corners.set(corners.size() - 1, corners.getLast() + text);
			return this;
		}

		@Override public VertexConsumer addVertex(float x, float y, float z) {
			corners.add("");
			return add(Math.round(x * 100) + " " + Math.round(y * 100) + " " + Math.round(z * 100));
		}
		@Override public VertexConsumer setColor(int r, int g, int b, int a) { return setColor(a << 24 | r << 16 | g << 8 | b); }
		@Override public VertexConsumer setColor(int color) { return add(" #" + Integer.toHexString(color)); }
		@Override public VertexConsumer setUv(float u, float v) { return add(" uv " + u + " " + v); }
		@Override public VertexConsumer setUv1(int u, int v) { return this; }
		public VertexConsumer setUv3(float u, float v) { return this; }
		@Override public VertexConsumer setUv2(int u, int v) { return add(" light " + u + " " + v); }
		@Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
		@Override public VertexConsumer setLineWidth(float width) { return this; }
	}

	/** A letter, or the bar behind a name, which starts at another corner. */
	private static final class Letter extends WorldTextRenderable {
		private final float x, slant, z;
		private final int color;
		private final boolean bar;

		private Letter(float x, float slant, float z, int color, boolean bar) {
			this.x = x;
			this.slant = slant;
			this.z = z;
			this.color = color;
			this.bar = bar;
		}

		@Override public RenderType renderType(Font.DisplayMode mode) { return RenderTypes.text(Identifier.withDefaultNamespace("test")); }

		@Override
		public void render(Matrix4fc pose, VertexConsumer to, int light, boolean flat) {
			if (bar) {
				to.addVertex(pose, x, 9, z).setColor(color).setUv(0, 0).setLight(light);
				to.addVertex(pose, x + 40, 9, z).setColor(color).setUv(0, 1).setLight(light);
				to.addVertex(pose, x + 40, 0, z).setColor(color).setUv(1, 1).setLight(light);
				to.addVertex(pose, x, 0, z).setColor(color).setUv(1, 0).setLight(light);
			} else {
				to.addVertex(pose, x + slant, 1, z).setColor(color).setUv(0.25F, 0.5F).setLight(light);
				to.addVertex(pose, x, 8, z).setColor(color).setUv(0.25F, 0.75F).setLight(light);
				to.addVertex(pose, x + 5, 8, z).setColor(color).setUv(0.5F, 0.75F).setLight(light);
				to.addVertex(pose, x + 5 + slant, 1, z).setColor(color).setUv(0.5F, 0.5F).setLight(light);
			}
		}
	}

	private record Line(List<Letter> letters) implements Font.PreparedText, PreparedTextCacheable {
		@Override public boolean vanadium$isCacheable() { return true; }
		@Override public ScreenRectangle bounds() { return null; }
		@Override public void visit(Font.GlyphVisitor visitor) { letters.forEach(visitor::acceptRenderable); }
	}

	private static List<String> draw(Font.PreparedText text) {
		Matrix4f pose = new Matrix4f().rotateXYZ(0.3F, 0.7F, 0.1F).translate(1, 2, 3).scale(-0.025F, 0.025F, 1);
		Sheet sheet = new Sheet();
		text.visit(new Font.GlyphVisitor() {
			@Override public void acceptRenderable(TextRenderable letter) { letter.render(pose, sheet, 0xF000A0, false); }
		});
		return sheet.corners;
	}

	@Test
	void keptLettersStandWhereTheGamePutsThem() {
		List<Letter> name = new ArrayList<>(List.of(new Letter(-1, 0, -0.01F, 0x40000000, true)));
		for (int i = 0; i < 12; i++) name.add(new Letter(i * 6, 0, 0, 0xFFFF8000, false));
		List<Letter> slanted = List.of(new Letter(0, 1, 0, -1, false), new Letter(6, 1, 0, -1, false));
		List<Letter> rainbow = new ArrayList<>();
		for (int i = 0; i < 12; i++) rainbow.add(new Letter(i * 6, 0, i * 0.03F, 0xFF000000 | i * 0x102030, i == 5));
		for (List<Letter> letters : List.of(name, slanted, rainbow)) {
			Line line = new Line(letters);
			KeptText kept = KeptText.of(PLAIN, line, Font.DisplayMode.NORMAL);
			assertNotNull(kept);
			assertEquals(letters.size() * 4, draw(line).size());
			assertEquals(draw(line), draw(kept));
			assertEquals(draw(line), draw(KeptText.of(PLAIN, line, Font.DisplayMode.SEE_THROUGH, kept)));
		}
	}
}
