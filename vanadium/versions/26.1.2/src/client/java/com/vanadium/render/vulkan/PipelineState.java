package com.vanadium.render.vulkan;

import com.mojang.blaze3d.opengl.GlConst;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.vertex.VertexFormatElement;

import java.util.Optional;

/** Where this Minecraft version keeps the state of a pipeline. */
final class PipelineState {
	private PipelineState() {}

	/** OpenGL's comparison, or 0 without a depth test. */
	static int depthTest(RenderPipeline pipeline) {
		var state = pipeline.getDepthStencilState();
		return state == null ? 0 : GlConst.toGl(state.depthTest());
	}

	static boolean writesDepth(RenderPipeline pipeline) {
		var state = pipeline.getDepthStencilState();
		return state != null && state.writeDepth();
	}

	static float depthSlope(RenderPipeline pipeline) {
		var state = pipeline.getDepthStencilState();
		return state == null ? 0f : state.depthBiasScaleFactor();
	}

	static float depthConstant(RenderPipeline pipeline) {
		var state = pipeline.getDepthStencilState();
		return state == null ? 0f : state.depthBiasConstant();
	}

	/** Red, green, blue and alpha from the lowest bit up. */
	static int colorMask(RenderPipeline pipeline) {
		return pipeline.getColorTargetState().writeMask();
	}

	static Optional<BlendFunction> blend(RenderPipeline pipeline) {
		return pipeline.getColorTargetState().blendFunction();
	}

	static boolean orReverse(RenderPipeline pipeline) {
		return false;
	}

	static boolean normalized(VertexFormatElement element) {
		return element.normalized();
	}

	static int baseVertex(RenderPass.Draw<?> draw) {
		return draw.baseVertex();
	}
}
