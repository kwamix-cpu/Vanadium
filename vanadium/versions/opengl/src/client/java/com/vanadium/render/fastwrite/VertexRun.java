package com.vanadium.render.fastwrite;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.jspecify.annotations.Nullable;

/** A vertex buffer that hands out room for several complete vertices at once. */
public interface VertexRun {
	/** Null when {@code count} more do not fit, single vertices are unfinished, or {@link VertexRuns} cannot write the format. */
	@Nullable Layout vanadium$layout(int count);

	/** The address of the first of {@code count} vertices, all of which must be written in full. */
	long vanadium$reserveVertices(int count);

	/** Byte offsets within a vertex, -1 for what the format does not have. The position is always first. */
	record Layout(int stride, int color, int uv, int overlay, int light, int normal, boolean entity) {
		public Layout(int stride, int color, int uv, int overlay, int light, int normal) {
			this(stride, color, uv, overlay, light, normal,
				stride == 36 && color == 12 && uv == 16 && overlay == 24 && light == 28 && normal == 32);
		}
	}

	/** Passes everything on to two buffers, such as an item and its glint. */
	interface Pair {
		VertexConsumer vanadium$first();

		VertexConsumer vanadium$second();
	}

	/** Moves texture coordinates onto a sprite of an atlas. */
	interface OnSprite {
		VertexConsumer vanadium$delegate();

		TextureAtlasSprite vanadium$sprite();
	}
}
