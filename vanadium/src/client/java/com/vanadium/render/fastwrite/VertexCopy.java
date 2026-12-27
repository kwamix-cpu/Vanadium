package com.vanadium.render.fastwrite;

import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/** Finished vertices of text, written again somewhere else. */
public final class VertexCopy {
	private VertexCopy() {}

	/** Layout of the vertices {@code consumer} writes, if text in it can be copied. */
	public static @Nullable FastVertexLayout textLayout(VertexConsumer consumer) {
		FastBufferState builder = FastVertexBuffer.access(consumer);
		FastVertexLayout layout = builder == null ? null : FastVertexBuffer.layout(builder);
		return FastVertexBuffer.LITTLE_ENDIAN && layout != null && layout.color >= 0 && layout.light >= 0
			&& (layout == FastVertexLayout.WORLD_TEXT || layout == FastVertexLayout.COLOR_FIRST_TEXT) ? layout : null;
	}

	/** Appends {@code data}, vertices of {@code layout}, moved by {@code (x, y, z)}. */
	public static void append(VertexConsumer consumer, FastVertexLayout layout, int[] data, float x, float y, float z) {
		int words = layout.stride >> 2;
		int count = data.length / words;
		FastBufferState builder = FastVertexBuffer.access(consumer);
		long address = builder != null && FastVertexBuffer.layout(builder) == layout ? FastVertexBuffer.reserve(builder, layout, count) : 0L;
		if (address == 0L) {
			emit(consumer, layout, data, words, x, y, z);
			return;
		}
		long at = address;
		for (int i = 0; i < data.length; i += words) {
			MemoryUtil.memPutFloat(at, Float.intBitsToFloat(data[i]) + x);
			MemoryUtil.memPutFloat(at + 4, Float.intBitsToFloat(data[i + 1]) + y);
			MemoryUtil.memPutFloat(at + 8, Float.intBitsToFloat(data[i + 2]) + z);
			for (int j = 3; j < words; j++) MemoryUtil.memPutInt(at + 4L * j, data[i + j]);
			at += layout.stride;
		}
		FastVertexBuffer.finish(builder, at - layout.stride, count);
	}

	/** Appends letters given by {@link com.vanadium.render.gui.KeptText#CORNER} floats and one ARGB color per corner, moved by {@code pose}. */
	public static void place(VertexConsumer consumer, Matrix4fc pose, float[] corners, int[] colors, int light) {
		int count = colors.length;
		FastBufferState builder = FastVertexBuffer.access(consumer);
		FastVertexLayout layout = builder == null ? null : FastVertexBuffer.layout(builder);
		// Text seen through walls has no light.
		boolean lit = layout == FastVertexLayout.WORLD_TEXT || layout == FastVertexLayout.COLOR_FIRST_TEXT;
		long address = !lit && layout != FastVertexLayout.UI_TEXT ? 0L : FastVertexBuffer.reserve(builder, layout, count);
		if (address == 0L) {
			for (int i = 0, c = 0; i < count; i++, c += 5) {
				consumer.addVertex(pose, corners[c], corners[c + 1], corners[c + 2]).setColor(colors[i])
					.setUv(corners[c + 3], corners[c + 4]).setLight(light);
			}
			return;
		}
		float m00 = pose.m00(), m01 = pose.m01(), m02 = pose.m02(), m10 = pose.m10(), m11 = pose.m11(), m12 = pose.m12();
		float m20 = pose.m20(), m21 = pose.m21(), m22 = pose.m22(), m30 = pose.m30(), m31 = pose.m31(), m32 = pose.m32();
		int packedLight = FastVertexBuffer.packUv(light);
		long at = address;
		for (int i = 0, c = 0; i < count; i++, c += 5) {
			float x = corners[c], y = corners[c + 1], z = corners[c + 2];
			MemoryUtil.memPutFloat(at, m00 * x + m10 * y + m20 * z + m30);
			MemoryUtil.memPutFloat(at + 4, m01 * x + m11 * y + m21 * z + m31);
			MemoryUtil.memPutFloat(at + 8, m02 * x + m12 * y + m22 * z + m32);
			MemoryUtil.memPutInt(at + layout.color, FastVertexBuffer.packColor(colors[i]));
			MemoryUtil.memPutFloat(at + layout.uv, corners[c + 3]);
			MemoryUtil.memPutFloat(at + layout.uv + 4, corners[c + 4]);
			if (lit) MemoryUtil.memPutInt(at + layout.light, packedLight);
			at += layout.stride;
		}
		FastVertexBuffer.finish(builder, at - layout.stride, count);
	}

	/**
	 * Appends upright letters of one color, given by their first and third corner as x, y, u, v. The second
	 * corner stands beside the first when {@code across}, and above or below it otherwise.
	 */
	public static void placeUpright(VertexConsumer consumer, Matrix4fc pose, float[] quads, float z, int color, boolean across, int light) {
		int count = quads.length >> 1;
		FastBufferState builder = FastVertexBuffer.access(consumer);
		FastVertexLayout layout = builder == null ? null : FastVertexBuffer.layout(builder);
		// Text seen through walls has no light.
		boolean lit = layout == FastVertexLayout.WORLD_TEXT || layout == FastVertexLayout.COLOR_FIRST_TEXT;
		long address = !lit && layout != FastVertexLayout.UI_TEXT ? 0L : FastVertexBuffer.reserve(builder, layout, count);
		if (address == 0L) {
			for (int c = 0; c < quads.length; c += 8) {
				float x0 = quads[c], y0 = quads[c + 1], u0 = quads[c + 2], v0 = quads[c + 3];
				float x1 = quads[c + 4], y1 = quads[c + 5], u1 = quads[c + 6], v1 = quads[c + 7];
				consumer.addVertex(pose, x0, y0, z).setColor(color).setUv(u0, v0).setLight(light);
				consumer.addVertex(pose, across ? x1 : x0, across ? y0 : y1, z).setColor(color).setUv(u0, v1).setLight(light);
				consumer.addVertex(pose, x1, y1, z).setColor(color).setUv(u1, v1).setLight(light);
				consumer.addVertex(pose, across ? x0 : x1, across ? y1 : y0, z).setColor(color).setUv(u1, v0).setLight(light);
			}
			return;
		}
		float m00 = pose.m00(), m01 = pose.m01(), m02 = pose.m02(), m10 = pose.m10(), m11 = pose.m11(), m12 = pose.m12();
		float tx = pose.m20() * z + pose.m30(), ty = pose.m21() * z + pose.m31(), tz = pose.m22() * z + pose.m32();
		int packedColor = FastVertexBuffer.packColor(color);
		int stride = layout.stride, uv = layout.uv, colorAt = layout.color;
		int lightAt = lit ? layout.light : colorAt, last = lit ? FastVertexBuffer.packUv(light) : packedColor;
		long at = address;
		for (int c = 0; c < quads.length; c += 8) {
			float x0 = quads[c], y0 = quads[c + 1], u0 = quads[c + 2], v0 = quads[c + 3];
			float x1 = quads[c + 4], y1 = quads[c + 5], u1 = quads[c + 6], v1 = quads[c + 7];
			float ax = m00 * x0 + tx, ay = m01 * x0 + ty, az = m02 * x0 + tz;
			float bx = m00 * x1 + tx, by = m01 * x1 + ty, bz = m02 * x1 + tz;
			float cx = m10 * y0, cy = m11 * y0, cz = m12 * y0;
			float dx = m10 * y1, dy = m11 * y1, dz = m12 * y1;
			vertex(at, ax + cx, ay + cy, az + cz, uv, u0, v0, colorAt, packedColor, lightAt, last);
			at += stride;
			if (across) vertex(at, bx + cx, by + cy, bz + cz, uv, u0, v1, colorAt, packedColor, lightAt, last);
			else vertex(at, ax + dx, ay + dy, az + dz, uv, u0, v1, colorAt, packedColor, lightAt, last);
			at += stride;
			vertex(at, bx + dx, by + dy, bz + dz, uv, u1, v1, colorAt, packedColor, lightAt, last);
			at += stride;
			if (across) vertex(at, ax + dx, ay + dy, az + dz, uv, u1, v0, colorAt, packedColor, lightAt, last);
			else vertex(at, bx + cx, by + cy, bz + cz, uv, u1, v0, colorAt, packedColor, lightAt, last);
			at += stride;
		}
		FastVertexBuffer.finish(builder, at - stride, count);
	}

	private static void vertex(long at, float x, float y, float z, int uv, float u, float v, int colorAt, int color, int lightAt, int light) {
		MemoryUtil.memPutFloat(at, x);
		MemoryUtil.memPutFloat(at + 4, y);
		MemoryUtil.memPutFloat(at + 8, z);
		MemoryUtil.memPutFloat(at + uv, u);
		MemoryUtil.memPutFloat(at + uv + 4, v);
		MemoryUtil.memPutInt(at + colorAt, color);
		MemoryUtil.memPutInt(at + lightAt, light);
	}

	/** For a consumer another mod has wrapped. */
	private static void emit(VertexConsumer consumer, FastVertexLayout layout, int[] data, int words, float x, float y, float z) {
		for (int i = 0; i < data.length; i += words) {
			int color = data[i + (layout.color >> 2)];
			consumer.addVertex(Float.intBitsToFloat(data[i]) + x, Float.intBitsToFloat(data[i + 1]) + y, Float.intBitsToFloat(data[i + 2]) + z)
				.setColor(color & 0xFF00FF00 | color >>> 16 & 0xFF | (color & 0xFF) << 16)
				.setUv(Float.intBitsToFloat(data[i + (layout.uv >> 2)]), Float.intBitsToFloat(data[i + (layout.uv >> 2) + 1]))
				.setLight(data[i + (layout.light >> 2)]);
		}
	}
}
