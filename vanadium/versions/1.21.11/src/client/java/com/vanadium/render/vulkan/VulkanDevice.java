package com.vanadium.render.vulkan;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import org.jspecify.annotations.Nullable;

import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Supplier;

public final class VulkanDevice extends VulkanDeviceBase implements GpuDevice {
	private final Encoder encoder;

	public VulkanDevice(long window, ShaderSource source) throws VulkanUnavailable {
		super(new VkGpu(window), window, source);
		encoder = new Encoder();
	}

	@Override
	public CommandEncoder createCommandEncoder() {
		return encoder;
	}

	private final class Encoder extends VulkanEncoderBase implements CommandEncoder {
		Encoder() {
			super(VulkanDevice.this.gpu, VulkanDevice.this.draws, VulkanDevice.this.presenter);
		}

		@Override
		public RenderPass createRenderPass(Supplier<String> label, GpuTextureView color, OptionalInt clearColor) {
			return createRenderPass(label, color, clearColor, null, OptionalDouble.empty());
		}

		@Override
		public RenderPass createRenderPass(Supplier<String> label, GpuTextureView color, OptionalInt clearColor, @Nullable GpuTextureView depth, OptionalDouble clearDepth) {
			open(color, clearColor, depth, clearDepth);
			return new Pass(draws);
		}

		@Override
		public GpuBuffer.MappedView mapBuffer(GpuBuffer buffer, boolean read, boolean write) {
			return mapBuffer(buffer.slice(), read, write);
		}

		@Override
		public void writeToTexture(GpuTexture texture, NativeImage image) {
			writeToTexture(texture, image, 0, 0, 0, 0, texture.getWidth(0), texture.getHeight(0), 0, 0);
		}
	}

	private static final class Pass extends VulkanPassBase implements RenderPass {
		Pass(VulkanDraws draws) {
			super(draws);
		}
	}
}
