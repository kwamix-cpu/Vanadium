package com.vanadium.render.vulkan;

import com.mojang.blaze3d.opengl.GlConst;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.CompiledRenderPipeline;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.PolygonMode;
import com.mojang.blaze3d.preprocessor.GlslPreprocessor;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.vulkan.VK12.*;

/** The game's pipelines, compiled for the card on first use. */
final class VulkanPipelines {
	/** A compiled pipeline. The card needs one for each {@link Depth}. */
	static final class Compiled implements CompiledRenderPipeline {
		final RenderPipeline info;
		boolean valid;
		long vertex, fragment, setLayout, layout;
		final long[] handles = new long[3];
		/** What is bound at each position: its number in {@link Names}, and its kind. */
		int[] names = {};
		GlslToVulkan.Kind[] kinds = {};
		int[] texelFormats = {};
		boolean hasVertices;

		Compiled(RenderPipeline info) {
			this.info = info;
		}

		@Override
		public boolean isValid() {
			return valid;
		}
	}

	/** Numbers for the names of uniforms and samplers, so a pass can keep them in arrays. */
	static final class Names {
		private static final Map<String, Integer> IDS = new HashMap<>();

		static int of(String name) {
			Integer id = IDS.get(name);
			if (id == null) IDS.put(name, id = IDS.size());
			return id;
		}
	}

	private final VkGpu gpu;
	private final ShaderSource source;
	private final Map<RenderPipeline, Compiled> compiled = new IdentityHashMap<>();
	private final long cache;
	private long compiler, options;

	VulkanPipelines(VkGpu gpu, ShaderSource source) {
		this.gpu = gpu;
		this.source = source;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var pointer = stack.mallocLong(1);
			VkGpu.check(vkCreatePipelineCache(gpu.device, VkPipelineCacheCreateInfo.calloc(stack).sType$Default(), null, pointer), "create a pipeline cache");
			cache = pointer.get(0);
		}
	}

	Compiled get(RenderPipeline pipeline) {
		Compiled result = compiled.get(pipeline);
		return result != null ? result : compile(pipeline, source);
	}

	Compiled precompile(RenderPipeline pipeline, ShaderSource custom) {
		Compiled result = compiled.get(pipeline);
		if (result == null) result = compile(pipeline, custom == null ? source : custom);
		if (result.valid) handle(result, pipeline.wantsDepthTexture() ? Depth.USED : Depth.NONE);
		return result;
	}

	void clear() {
		for (Compiled each : compiled.values()) {
			if (!each.valid) continue;
			each.valid = false;
			gpu.later(() -> {
				for (long handle : each.handles) if (handle != 0L) vkDestroyPipeline(gpu.device, handle, null);
				vkDestroyPipelineLayout(gpu.device, each.layout, null);
				vkDestroyDescriptorSetLayout(gpu.device, each.setLayout, null);
				vkDestroyShaderModule(gpu.device, each.vertex, null);
				vkDestroyShaderModule(gpu.device, each.fragment, null);
			});
		}
		compiled.clear();
	}

	private Compiled compile(RenderPipeline pipeline, ShaderSource shaders) {
		Compiled result = new Compiled(pipeline);
		compiled.put(pipeline, result);
		try {
			var format = pipeline.getVertexFormat();
			var translator = new GlslToVulkan(format.getElementAttributeNames(), format.getElements().stream().map(element ->
				PipelineState.normalized(element) ? "" : switch (element.type()) {
					case FLOAT -> "";
					case BYTE, SHORT, INT -> "i";
					case UBYTE, USHORT, UINT -> "u";
				}).toList());
			String vertex = translator.vertex(load(shaders, pipeline, ShaderType.VERTEX));
			String fragment = translator.fragment(load(shaders, pipeline, ShaderType.FRAGMENT));
			result.vertex = module(vertex, Shaderc.shaderc_vertex_shader, pipeline.getVertexShader().toString());
			result.fragment = module(fragment, Shaderc.shaderc_fragment_shader, pipeline.getFragmentShader().toString());
			result.hasVertices = !format.getElements().isEmpty();
			layout(result, translator.inputs());
			result.valid = true;
		} catch (RuntimeException e) {
			VkGpu.LOGGER.error("Couldn't compile pipeline {} for Vulkan: {}", pipeline.getLocation(), e.getMessage());
		}
		return result;
	}

	private static String load(ShaderSource shaders, RenderPipeline pipeline, ShaderType type) {
		var id = type == ShaderType.VERTEX ? pipeline.getVertexShader() : pipeline.getFragmentShader();
		String text = shaders.get(id, type);
		if (text == null) throw new IllegalArgumentException("no source for " + id);
		return GlslPreprocessor.injectDefines(text, pipeline.getShaderDefines());
	}

	private long module(String text, int stage, String name) {
		if (compiler == 0L) {
			compiler = Shaderc.shaderc_compiler_initialize();
			options = Shaderc.shaderc_compile_options_initialize();
			Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_vulkan, Shaderc.shaderc_env_version_vulkan_1_2);
			Shaderc.shaderc_compile_options_set_optimization_level(options, Shaderc.shaderc_optimization_level_performance);
			Shaderc.shaderc_compile_options_set_suppress_warnings(options);
		}
		ByteBuffer bytes = MemoryUtil.memUTF8(text, false);
		long result = 0L;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			result = Shaderc.shaderc_compile_into_spv(compiler, bytes, stage, stack.UTF8(name), stack.UTF8("main"), options);
			if (Shaderc.shaderc_result_get_compilation_status(result) != Shaderc.shaderc_compilation_status_success) {
				throw new IllegalArgumentException(name + ": " + Shaderc.shaderc_result_get_error_message(result));
			}
			var pointer = stack.mallocLong(1);
			VkGpu.check(vkCreateShaderModule(gpu.device, VkShaderModuleCreateInfo.calloc(stack).sType$Default()
				.pCode(Shaderc.shaderc_result_get_bytes(result)), null, pointer), "load the shader " + name);
			return pointer.get(0);
		} finally {
			if (result != 0L) Shaderc.shaderc_result_release(result);
			MemoryUtil.memFree(bytes);
		}
	}

	private void layout(Compiled result, List<GlslToVulkan.Input> inputs) {
		int count = inputs.size();
		result.names = new int[count];
		result.kinds = new GlslToVulkan.Kind[count];
		result.texelFormats = new int[count];
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var bindings = VkDescriptorSetLayoutBinding.calloc(count, stack);
			for (int i = 0; i < count; i++) {
				GlslToVulkan.Input input = inputs.get(i);
				result.names[i] = Names.of(input.name());
				result.kinds[i] = input.kind();
				if (input.kind() == GlslToVulkan.Kind.TEXELS) {
					for (var uniform : result.info.getUniforms()) {
						if (uniform.name().equals(input.name()) && uniform.textureFormat() != null) result.texelFormats[i] = VulkanTexture.format(uniform.textureFormat());
					}
				}
				bindings.get(i).binding(i).descriptorCount(1).stageFlags(VK_SHADER_STAGE_ALL_GRAPHICS).descriptorType(type(input.kind()));
			}
			var pointer = stack.mallocLong(1);
			VkGpu.check(vkCreateDescriptorSetLayout(gpu.device, VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default()
				.flags(KHRPushDescriptor.VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR).pBindings(bindings), null, pointer), "create a set layout");
			result.setLayout = pointer.get(0);
			VkGpu.check(vkCreatePipelineLayout(gpu.device, VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
				.pSetLayouts(stack.longs(result.setLayout)), null, pointer), "create a pipeline layout");
			result.layout = pointer.get(0);
		}
	}

	static int type(GlslToVulkan.Kind kind) {
		return switch (kind) {
			case BLOCK -> VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
			case TEXELS -> VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER;
			case SAMPLER -> VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
		};
	}

	/** Whether a pass has depth. IGNORED is for one without that goes on inside another that has it. */
	enum Depth { NONE, USED, IGNORED }

	long handle(Compiled pipeline, Depth depth) {
		long known = pipeline.handles[depth.ordinal()];
		return known != 0L ? known : (pipeline.handles[depth.ordinal()] = create(pipeline, depth));
	}

	private long create(Compiled compiled, Depth depth) {
		RenderPipeline info = compiled.info;
		VertexFormat format = info.getVertexFormat();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
			ByteBuffer main = stack.UTF8("main");
			stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(compiled.vertex).pName(main);
			stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(compiled.fragment).pName(main);

			var vertices = VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
			List<VertexFormatElement> elements = format.getElements();
			if (!elements.isEmpty()) {
				var bindings = VkVertexInputBindingDescription.calloc(1, stack);
				bindings.get(0).stride(format.getVertexSize()).inputRate(VK_VERTEX_INPUT_RATE_VERTEX);
				var attributes = VkVertexInputAttributeDescription.calloc(elements.size(), stack);
				for (int i = 0; i < elements.size(); i++) {
					VertexFormatElement element = elements.get(i);
					int offset = format.getOffset(element);
					attributes.get(i).location(i).offset(offset).format(vertexFormat(element, format.getVertexSize() - offset));
				}
				vertices.pVertexBindingDescriptions(bindings).pVertexAttributeDescriptions(attributes);
			}
			var assembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default().topology(topology(GlConst.toGl(info.getVertexFormatMode())));
			var viewport = VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default().viewportCount(1).scissorCount(1);

			float slope = PipelineState.depthSlope(info), constant = PipelineState.depthConstant(info);
			// Rows go up in OpenGL and down in Vulkan. The images stay the same, so the winding turns around.
			var raster = VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default().lineWidth(1f)
				.cullMode(info.isCull() ? VK_CULL_MODE_BACK_BIT : VK_CULL_MODE_NONE).frontFace(VK_FRONT_FACE_CLOCKWISE)
				.polygonMode(info.getPolygonMode() == PolygonMode.WIREFRAME && gpu.wireframe ? VK_POLYGON_MODE_LINE : VK_POLYGON_MODE_FILL)
				.depthBiasEnable(slope != 0f || constant != 0f).depthBiasSlopeFactor(slope).depthBiasConstantFactor(constant);
			var samples = VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default().rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);

			var depths = VkPipelineDepthStencilStateCreateInfo.calloc(stack).sType$Default();
			int compare = PipelineState.depthTest(info);
			if (depth == Depth.USED && compare != 0) {
				// OpenGL counts its comparisons in the same order.
				depths.depthTestEnable(true).depthWriteEnable(PipelineState.writesDepth(info)).depthCompareOp(compare - 512);
			}

			var blending = VkPipelineColorBlendAttachmentState.calloc(1, stack);
			blending.get(0).colorWriteMask(PipelineState.colorMask(info));
			BlendFunction blend = PipelineState.blend(info).orElse(null);
			if (blend != null) {
				blending.get(0).blendEnable(true).colorBlendOp(VK_BLEND_OP_ADD).alphaBlendOp(VK_BLEND_OP_ADD)
					.srcColorBlendFactor(factor(GlConst.toGl(blend.sourceColor()))).dstColorBlendFactor(factor(GlConst.toGl(blend.destColor())))
					.srcAlphaBlendFactor(factor(GlConst.toGl(blend.sourceAlpha()))).dstAlphaBlendFactor(factor(GlConst.toGl(blend.destAlpha())));
			}
			var blends = VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default().pAttachments(blending);
			if (gpu.logicOps && PipelineState.orReverse(info)) blends.logicOpEnable(true).logicOp(VK_LOGIC_OP_OR_REVERSE);

			var dynamic = VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
				.pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));
			var rendering = VkPipelineRenderingCreateInfoKHR.calloc(stack).sType$Default().colorAttachmentCount(1)
				.pColorAttachmentFormats(stack.ints(VK_FORMAT_R8G8B8A8_UNORM))
				.depthAttachmentFormat(depth != Depth.NONE ? VK_FORMAT_D32_SFLOAT : VK_FORMAT_UNDEFINED);
			var create = VkGraphicsPipelineCreateInfo.calloc(1, stack);
			create.get(0).sType$Default().pNext(rendering.address()).pStages(stages).pVertexInputState(vertices).pInputAssemblyState(assembly)
				.pViewportState(viewport).pRasterizationState(raster).pMultisampleState(samples).pDepthStencilState(depths)
				.pColorBlendState(blends).pDynamicState(dynamic).layout(compiled.layout);
			var pointer = stack.mallocLong(1);
			VkGpu.check(vkCreateGraphicsPipelines(gpu.device, cache, create, null, pointer), "create the pipeline " + info.getLocation());
			return pointer.get(0);
		}
	}

	private static int topology(int mode) {
		return switch (mode) {
			case 0 -> VK_PRIMITIVE_TOPOLOGY_POINT_LIST;
			case 1 -> VK_PRIMITIVE_TOPOLOGY_LINE_LIST;
			case 3 -> VK_PRIMITIVE_TOPOLOGY_LINE_STRIP;
			case 5 -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
			case 6 -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_FAN;
			default -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
		};
	}

	private static int factor(int gl) {
		return switch (gl) {
			case 0 -> VK_BLEND_FACTOR_ZERO;
			case 1 -> VK_BLEND_FACTOR_ONE;
			case 768 -> VK_BLEND_FACTOR_SRC_COLOR;
			case 769 -> VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
			case 770 -> VK_BLEND_FACTOR_SRC_ALPHA;
			case 771 -> VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
			case 772 -> VK_BLEND_FACTOR_DST_ALPHA;
			case 773 -> VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA;
			case 774 -> VK_BLEND_FACTOR_DST_COLOR;
			case 775 -> VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR;
			case 776 -> VK_BLEND_FACTOR_SRC_ALPHA_SATURATE;
			// The game never sets a blend constant, and OpenGL starts with zero.
			case 32769, 32771 -> VK_BLEND_FACTOR_ZERO;
			case 32770, 32772 -> VK_BLEND_FACTOR_ONE;
			default -> throw new IllegalArgumentException("blend factor " + gl);
		};
	}

	/** Three bytes or shorts are read as four where there is room, since few cards take three. */
	private static int vertexFormat(VertexFormatElement element, int room) {
		int count = element.count();
		if (count == 3 && element.type().size() < 4 && room >= element.type().size() * 4) count = 4;
		int base = switch (element.type()) {
			// First of the one to four component formats, for floats, normalized values and whole numbers.
			case FLOAT -> VK_FORMAT_R32_SFLOAT;
			case UBYTE -> PipelineState.normalized(element) ? VK_FORMAT_R8_UNORM : VK_FORMAT_R8_UINT;
			case BYTE -> PipelineState.normalized(element) ? VK_FORMAT_R8_SNORM : VK_FORMAT_R8_SINT;
			case USHORT -> PipelineState.normalized(element) ? VK_FORMAT_R16_UNORM : VK_FORMAT_R16_UINT;
			case SHORT -> PipelineState.normalized(element) ? VK_FORMAT_R16_SNORM : VK_FORMAT_R16_SINT;
			case UINT -> VK_FORMAT_R32_UINT;
			case INT -> VK_FORMAT_R32_SINT;
		};
		int step = switch (element.type()) {
			case FLOAT, UINT, INT -> 3;
			default -> 7;
		};
		// Between three and four bytes, Vulkan also lists the formats with blue first.
		int skip = count == 4 && element.type().size() == 1 ? 7 : 0;
		return base + (count - 1) * step + skip;
	}
}
