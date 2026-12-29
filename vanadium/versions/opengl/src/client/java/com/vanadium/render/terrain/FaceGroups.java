package com.vanadium.render.terrain;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.render.GlVendor;
import com.vanadium.core.terrain.QuadBuckets;
import com.vanadium.core.terrain.SectionVertexBaker;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;

/**
 * Sorts the faces of a section by the side they look to, so the sides that look away from the camera can
 * be left out. Graphics in the processor share its memory and have few units for vertices, so they gain
 * from it. A graphics card is done with those faces before it could pay for the extra draws.
 */
public final class FaceGroups {
	private static final ThreadLocal<SectionVertexBaker> BAKER = ThreadLocal.withInitial(SectionVertexBaker::new);
	/** Keep faces close to the camera through view bobbing and float rounding. */
	static final double MARGIN = 1.0;
	private static volatile boolean enabled;

	private FaceGroups() {}

	/** Render thread, when the arenas come into use. */
	static void configure() {
		var config = VanadiumCommon.config();
		var device = RenderSystem.getDevice();
		String forced = System.getProperty("vanadium.terrain.integrated");
		boolean integrated = forced != null ? Boolean.parseBoolean(forced) : GlVendor.isIntegrated(device.getRenderer(), device.getVendor());
		boolean enable = integrated && config.terrainDirectionalFaceCulling;
		if (enable && !enabled) {
			LoggerFactory.getLogger("Vanadium/Terrain").info("Integrated graphics ({}): faces that look away are not drawn", device.getRenderer());
		}
		enabled = enable;
	}

	static void enable(boolean value) {
		enabled = value;
	}

	/** Any thread. Reorders the vertices in place, or returns null and leaves them alone. */
	public static @Nullable QuadBuckets sort(ChunkSectionLayer layer, VertexFormat format, ByteBuffer vertices) {
		if (!enabled || !layer.pipeline().isCull() || format != DefaultVertexFormat.BLOCK || vertices.isReadOnly()) return null;
		int stride = format.getVertexSize();
		int count = vertices.remaining() / stride;
		if (count == 0 || count % 4 != 0 || vertices.remaining() != count * stride) return null;
		return BAKER.get().bake(vertices, count, stride, 0, 0, 0, true);
	}
}
