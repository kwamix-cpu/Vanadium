package com.vanadium.render.gui;

import com.vanadium.platform.WorldTextRenderable;
import com.vanadium.render.fastwrite.VertexCopy;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/**
 * World text whose letters were turned into corners once. Drawing it again only moves the corners to
 * where the text stands now, instead of asking every glyph for its quad. The idea comes from Vantix.
 * Render thread only.
 */
public final class KeptText implements Font.PreparedText, PreparedTextCacheable {
	/** Floats kept for one corner: position and texture coordinate. */
	public static final int CORNER = 5;
	private static final Matrix4f STILL = new Matrix4f();

	private final Font.DisplayMode mode;
	private final Run[] runs;
	private final @Nullable ScreenRectangle bounds;

	private KeptText(Font.DisplayMode mode, Run[] runs, @Nullable ScreenRectangle bounds) {
		this.mode = mode;
		this.runs = runs;
		this.bounds = bounds;
	}

	/** Null when the text changes by itself or is drawn in a way that cannot be kept. */
	public static @Nullable KeptText of(FormattedCharSequence text, Font.PreparedText prepared, Font.DisplayMode mode) {
		return of(text, prepared, mode, null);
	}

	/** Shares what it can with {@code like}, the same text in another color or mode, so that less has to be read. */
	public static @Nullable KeptText of(FormattedCharSequence text, Font.PreparedText prepared, Font.DisplayMode mode, @Nullable KeptText like) {
		if (!(prepared instanceof PreparedTextCacheable cacheable) || !cacheable.vanadium$isCacheable()) return null;
		// A player's face may still be loading.
		if (!text.accept((at, style, codePoint) -> !style.isObfuscated() && !(style.getFont() instanceof FontDescription.PlayerSprite))) return null;
		Corners corners = new Corners(mode, like);
		prepared.visit(corners);
		return corners.finish() ? new KeptText(mode, corners.runs.toArray(Run[]::new), prepared.bounds()) : null;
	}

	/** The same letters use other render types when seen through walls. */
	public boolean fits(Font.DisplayMode wanted) {
		return mode == wanted;
	}

	@Override
	public boolean vanadium$isCacheable() {
		return true;
	}

	@Override
	public void visit(Font.GlyphVisitor visitor) {
		for (Run run : runs) visitor.acceptRenderable(run);
	}

	@Override
	public @Nullable ScreenRectangle bounds() {
		return bounds;
	}

	/** Neighbouring letters that share a draw. */
	private abstract static class Run extends WorldTextRenderable {
		private final RenderType type;

		private Run(RenderType type) {
			this.type = type;
		}

		@Override
		public final RenderType renderType(Font.DisplayMode mode) {
			return type;
		}
	}

	private static final class Loose extends Run {
		private final float[] corners;
		private final int[] colors;

		private Loose(RenderType type, float[] corners, int[] colors) {
			super(type);
			this.corners = corners;
			this.colors = colors;
		}

		@Override
		public void render(Matrix4fc pose, VertexConsumer consumer, int light, boolean flat) {
			VertexCopy.place(consumer, pose, corners, colors, light);
		}
	}

	/** Upright letters of one color. A crowd's names are read from memory every frame, so small matters. */
	private static final class Upright extends Run {
		private final float[] quads;
		private final float z;
		private final int color;
		private final boolean across;

		private Upright(RenderType type, float[] quads, float z, int color, boolean across) {
			super(type);
			this.quads = quads;
			this.z = z;
			this.color = color;
			this.across = across;
		}

		@Override
		public void render(Matrix4fc pose, VertexConsumer consumer, int light, boolean flat) {
			VertexCopy.placeUpright(consumer, pose, quads, z, color, across, light);
		}
	}

	/** Collects what the letters write. */
	private static final class Corners implements Font.GlyphVisitor, VertexConsumer {
		private final @Nullable KeptText like;
		private final Font.DisplayMode mode;
		private final List<Run> runs = new ArrayList<>(2);
		private @Nullable RenderType type;
		private float[] corners = new float[64 * CORNER];
		private int[] colors = new int[64];
		private int count;
		private boolean odd;

		private Corners(Font.DisplayMode mode, @Nullable KeptText like) {
			this.mode = mode;
			this.like = like;
		}

		@Override
		public void acceptRenderable(TextRenderable glyph) {
			RenderType next = glyph.renderType(mode);
			if (next != type) {
				endRun();
				type = next;
				odd |= !"QUADS".equals(next.primitiveTopology().name());
			}
			glyph.render(STILL, this, 0, false);
		}

		private void endRun() {
			if (count > 0) {
				odd |= (count & 3) != 0;
				if (!odd && !addUpright()) {
					runs.add(new Loose(type, Arrays.copyOf(corners, count * CORNER), Arrays.copyOf(colors, count)));
				}
				count = 0;
			}
		}

		/** Splits the letters where color, depth or corner order changes. False when that is often. */
		private boolean addUpright() {
			List<Upright> parts = new ArrayList<>(2);
			int most = Math.max(2, count / 16);
			for (int start = 0; start < count; ) {
				int kind = order(start);
				if (kind == 0 || parts.size() == most) return false;
				int end = start + 4;
				while (end < count && colors[end] == colors[start] && corners[end * CORNER + 2] == corners[start * CORNER + 2]
						&& order(end) == kind) end += 4;
				float[] quads = new float[(end - start) * 2];
				for (int from = start, to = 0; from < end; from += 4) {
					for (int corner = from; corner <= from + 2; corner += 2, to += 4) {
						int at = corner * CORNER;
						quads[to] = corners[at];
						quads[to + 1] = corners[at + 1];
						quads[to + 2] = corners[at + 3];
						quads[to + 3] = corners[at + 4];
					}
				}
				parts.add(new Upright(type, shared(quads), corners[start * CORNER + 2], colors[start], kind == 2));
				start = end;
			}
			runs.addAll(parts);
			return true;
		}

		private float[] shared(float[] quads) {
			if (like != null) {
				for (Run run : like.runs) {
					if (run instanceof Upright other && Arrays.equals(other.quads, quads)) return other.quads;
				}
			}
			return quads;
		}

		/** 1 when the second corner lies below or above the first, 2 when it lies beside it, 0 for any other shape. */
		private int order(int first) {
			int a = first * CORNER, b = a + CORNER, c = b + CORNER, d = c + CORNER;
			if (colors[first] != colors[first + 1] || colors[first] != colors[first + 2] || colors[first] != colors[first + 3]) return 0;
			if (corners[a + 2] != corners[b + 2] || corners[a + 2] != corners[c + 2] || corners[a + 2] != corners[d + 2]) return 0;
			// Every letter and bar runs through its texture in this order.
			if (!same(a, b, 3) || !same(c, d, 3) || !same(a, d, 4) || !same(b, c, 4)) return 0;
			if (same(a, b, 0) && same(c, d, 0) && same(a, d, 1) && same(b, c, 1)) return 1;
			return same(a, b, 1) && same(c, d, 1) && same(a, d, 0) && same(b, c, 0) ? 2 : 0;
		}

		private boolean finish() {
			endRun();
			return !odd;
		}

		private boolean same(int a, int b, int value) {
			return corners[a + value] == corners[b + value];
		}

		@Override
		public VertexConsumer addVertex(float x, float y, float z) {
			if (count == colors.length) {
				corners = Arrays.copyOf(corners, corners.length * 2);
				colors = Arrays.copyOf(colors, count * 2);
			}
			int at = count * CORNER;
			corners[at] = x;
			corners[at + 1] = y;
			corners[at + 2] = z;
			colors[count++] = -1;
			return this;
		}

		@Override
		public VertexConsumer setColor(int r, int g, int b, int a) {
			return setColor(a << 24 | r << 16 | g << 8 | b);
		}

		@Override
		public VertexConsumer setColor(int color) {
			colors[count - 1] = color;
			return this;
		}

		@Override
		public VertexConsumer setUv(float u, float v) {
			corners[count * CORNER - 2] = u;
			corners[count * CORNER - 1] = v;
			return this;
		}

		@Override
		public VertexConsumer setUv1(int u, int v) {
			return this;
		}

		/** New in 26.3. */
		public VertexConsumer setUv3(float u, float v) {
			return this;
		}

		@Override
		public VertexConsumer setUv2(int u, int v) {
			return this;
		}

		@Override
		public VertexConsumer setNormal(float x, float y, float z) {
			return this;
		}

		@Override
		public VertexConsumer setLineWidth(float width) {
			return this;
		}
	}
}
