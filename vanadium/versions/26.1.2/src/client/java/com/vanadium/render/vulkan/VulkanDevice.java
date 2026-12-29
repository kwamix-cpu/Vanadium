package com.vanadium.render.vulkan;

import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.GpuDeviceBackend;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.textures.GpuTextureView;
import org.jspecify.annotations.Nullable;

import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Supplier;

final class VulkanDevice extends VulkanDeviceBase implements GpuDeviceBackend {
	private final Encoder encoder;

	VulkanDevice(long window, ShaderSource source) throws VulkanUnavailable {
		super(new VkGpu(window), window, source);
		encoder = new Encoder();
	}

	@Override
	public CommandEncoderBackend createCommandEncoder() {
		return encoder;
	}

	private final class Encoder extends VulkanEncoderBase implements CommandEncoderBackend {
		Encoder() {
			super(VulkanDevice.this.gpu, VulkanDevice.this.draws, VulkanDevice.this.presenter);
		}

		@Override
		public RenderPassBackend createRenderPass(Supplier<String> label, GpuTextureView color, OptionalInt clearColor) {
			return createRenderPass(label, color, clearColor, null, OptionalDouble.empty());
		}

		@Override
		public RenderPassBackend createRenderPass(Supplier<String> label, GpuTextureView color, OptionalInt clearColor, @Nullable GpuTextureView depth, OptionalDouble clearDepth) {
			open(color, clearColor, depth, clearDepth);
			return new Pass(draws);
		}
	}

	private static final class Pass extends VulkanPassBase implements RenderPassBackend {
		Pass(VulkanDraws draws) {
			super(draws);
		}
	}
}
