package com.vanadium.render.fastwrite;

import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.client.renderer.texture.OverlayTexture;

import static org.lwjgl.system.MemoryUtil.memPutFloat;
import static org.lwjgl.system.MemoryUtil.memPutInt;

/** Writes whole terrain quads. Falls back to the normal vertex calls if the buffer is not a plain one. */
public final class TerrainQuadWriter {
	private static final int STRIDE = 28;

	private TerrainQuadWriter() {}

	/**
	 * @param positions x, y, z of the four corners
	 * @param uvs       packed as in {@code BakedQuad}: u in the high half
	 */
	public static void write(BufferBuilder buffer, float x, float y, float z, float[] positions, long[] uvs, int[] colors, int[] lights) {
		FastBufferState builder = FastVertexBuffer.LITTLE_ENDIAN ? FastVertexBuffer.access(buffer) : null;
		if (builder != null && FastVertexBuffer.layout(builder) == FastVertexLayout.BLOCK) {
			long address = FastVertexBuffer.reserve(builder, FastVertexLayout.BLOCK, 4);
			if (address != 0) {
				long at = address;
				for (int i = 0, p = 0; i < 4; i++, p += 3, at += STRIDE) {
					int color = colors[i];
					memPutFloat(at, positions[p] + x);
					memPutFloat(at + 4, positions[p + 1] + y);
					memPutFloat(at + 8, positions[p + 2] + z);
					memPutInt(at + 12, color & 0xFF00FF00 | color >>> 16 & 0xFF | (color & 0xFF) << 16);
					FastVertexLayout.putLongUnaligned(at + 16, Long.rotateLeft(uvs[i], 32));
					memPutInt(at + 24, lights[i]);
				}
				FastVertexBuffer.finish(builder, address + 3 * STRIDE, 4);
				return;
			}
		}
		for (int i = 0, p = 0; i < 4; i++, p += 3) {
			buffer.addVertex(positions[p] + x, positions[p + 1] + y, positions[p + 2] + z, colors[i],
				Float.intBitsToFloat((int) (uvs[i] >> 32)), Float.intBitsToFloat((int) uvs[i]),
				OverlayTexture.NO_OVERLAY, lights[i], 0f, 1f, 0f);
		}
	}
}
