package com.vanadium.render.engine;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/**
 * Holds the sky back until the solid world is drawn, so that only the pixels it really shows in are
 * colored. A projection that puts every point at the far end of the depth range lets the depth test
 * leave out what a block or mob already covers. The picture stays the same: nothing solid blends with
 * what is behind it.
 */
public final class LateSky {
	/** Can be switched while playing, for comparing both ways in one run. */
	public static boolean enabled = !"false".equals(System.getProperty("vanadium.lateSky"));
	private static final DepthStencilState BEHIND = new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false);

	private static final Map<RenderPipeline, RenderPipeline> PIPELINES = new IdentityHashMap<>();
	private static final Matrix4f UPLOADED = new Matrix4f().zero();
	private static final Matrix4f FAR = new Matrix4f();
	private static ProjectionMatrixBuffer buffer;
	private static GpuBufferSlice far;
	private static SkyRenderState held;

	private LateSky() {}

	/** Keeps {@code state} for {@link #take}. The matrix has to be sent before a render pass is open. */
	public static void hold(SkyRenderState state, Matrix4fc projection) {
		farthest(FAR.set(projection), RenderSystem.getDevice().getDeviceInfo().isZZeroToOne());
		if (buffer == null) buffer = new ProjectionMatrixBuffer("late sky");
		if (far == null || !FAR.equals(UPLOADED)) {
			far = buffer.getBuffer(FAR);
			UPLOADED.set(FAR);
		}
		held = state;
	}

	/** The sky that still has to be drawn in this frame, or null. */
	public static SkyRenderState take() {
		SkyRenderState state = held;
		held = null;
		return state;
	}

	public static void useFarProjection() {
		RenderSystem.setProjectionMatrix(far, ProjectionType.PERSPECTIVE);
	}

	/** Reversed depth ends at 0, which is the bottom of the range the graphics API clips to. */
	static Matrix4f farthest(Matrix4f projection, boolean zeroToOne) {
		float w = zeroToOne ? 0 : -1;
		return projection.m02(w * projection.m03()).m12(w * projection.m13()).m22(w * projection.m23()).m32(w * projection.m33());
	}

	/** The same pipeline, drawn only where nothing is in front. */
	public static RenderPipeline behind(RenderPipeline pipeline) {
		return PIPELINES.computeIfAbsent(pipeline, LateSky::copy);
	}

	private static RenderPipeline copy(RenderPipeline p) {
		ColorTargetState[] targets = p.getColorTargetStates();
		return RenderPipeline.builder(new RenderPipeline.Snippet(Optional.of(p.getVertexShader()), Optional.of(p.getFragmentShader()),
				Optional.of(p.getShaderDefines()), Optional.of(List.copyOf(p.getBindGroupLayouts())), targets, targets.length,
				Optional.of(BEHIND), Optional.of(p.getPolygonMode()), Optional.of(p.isCull()), p.getVertexFormatBindings(),
				Optional.of(p.getPrimitiveTopology())))
			.withLocation(Identifier.fromNamespaceAndPath("vanadium", p.getLocation().getPath() + "_behind"))
			.build();
	}

	/** Whether the flat square from -1 to 1 lies completely past one edge of the screen. */
	public static boolean offScreen(Matrix4fc projection, Matrix4fc model) {
		int left = 0, right = 0, down = 0, up = 0, back = 0;
		for (int corner = 0; corner < 4; corner++) {
			float x = (corner & 1) * 2 - 1, z = (corner & 2) - 1;
			float vx = model.m00() * x + model.m20() * z + model.m30();
			float vy = model.m01() * x + model.m21() * z + model.m31();
			float vz = model.m02() * x + model.m22() * z + model.m32();
			float cx = projection.m00() * vx + projection.m10() * vy + projection.m20() * vz + projection.m30();
			float cy = projection.m01() * vx + projection.m11() * vy + projection.m21() * vz + projection.m31();
			float cw = projection.m03() * vx + projection.m13() * vy + projection.m23() * vz + projection.m33();
			if (cx < -cw) left++;
			if (cx > cw) right++;
			if (cy < -cw) down++;
			if (cy > cw) up++;
			if (cw <= 0) back++;
		}
		return left == 4 || right == 4 || down == 4 || up == 4 || back == 4;
	}
}
