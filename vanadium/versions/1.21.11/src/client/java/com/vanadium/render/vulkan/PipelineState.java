package com.vanadium.render.vulkan;

import com.mojang.blaze3d.opengl.GlConst;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.LogicOp;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.vertex.VertexFormatElement;

import java.util.Optional;

/** Where this Minecraft version keeps the state of a pipeline. */
final class PipelineState {
	private PipelineState() {}

	/** OpenGL's comparison, or 0 without a depth test. */
	static int depthTest(RenderPipeline pipeline) {
		DepthTestFunction test = pipeline.getDepthTestFunction();
		return test == DepthTestFunction.NO_DEPTH_TEST ? 0 : GlConst.toGl(test);
	}

	static boolean writesDepth(RenderPipeline pipeline) {
		return pipeline.isWriteDepth();
	}

	static float depthSlope(RenderPipeline pipeline) {
		return pipeline.getDepthBiasScaleFactor();
	}

	static float depthConstant(RenderPipeline pipeline) {
		return pipeline.getDepthBiasConstant();
	}

	/** Red, green, blue and alpha from the lowest bit up. */
	static int colorMask(RenderPipeline pipeline) {
		return (pipeline.isWriteColor() ? 7 : 0) | (pipeline.isWriteAlpha() ? 8 : 0);
	}

	static Optional<BlendFunction> blend(RenderPipeline pipeline) {
		return pipeline.getBlendFunction();
	}

	static boolean orReverse(RenderPipeline pipeline) {
		return pipeline.getColorLogic() == LogicOp.OR_REVERSE;
	}

	static boolean normalized(VertexFormatElement element) {
		return element.usage() == VertexFormatElement.Usage.NORMAL || element.usage() == VertexFormatElement.Usage.COLOR;
	}

	static int baseVertex(RenderPass.Draw<?> draw) {
		return 0;
	}
}
