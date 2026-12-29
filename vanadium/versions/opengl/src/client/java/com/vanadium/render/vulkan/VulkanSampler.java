package com.vanadium.render.vulkan;

import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkSamplerCreateInfo;

import java.util.OptionalDouble;

import static org.lwjgl.vulkan.VK12.*;

final class VulkanSampler extends GpuSampler {
	private final VkGpu gpu;
	final long handle;
	private final AddressMode u, v;
	private final FilterMode min, mag;
	private final int anisotropy;
	private final OptionalDouble maxLod;
	private boolean closed;

	VulkanSampler(VkGpu gpu, AddressMode u, AddressMode v, FilterMode min, FilterMode mag, int anisotropy, OptionalDouble maxLod) {
		this.gpu = gpu;
		this.u = u;
		this.v = v;
		this.min = min;
		this.mag = mag;
		this.anisotropy = anisotropy;
		this.maxLod = maxLod;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			// The game's samplers blend between mip levels, whichever filter they use within one.
			var info = VkSamplerCreateInfo.calloc(stack).sType$Default().minFilter(filter(min)).magFilter(filter(mag))
				.mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR).addressModeU(address(u)).addressModeV(address(v))
				.addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE).maxLod((float) maxLod.orElse(1000.0));
			if (anisotropy > 1 && gpu.maxAnisotropy > 1f) info.anisotropyEnable(true).maxAnisotropy(Math.min(anisotropy, gpu.maxAnisotropy));
			var pointer = stack.mallocLong(1);
			VkGpu.check(vkCreateSampler(gpu.device, info, null, pointer), "create a sampler");
			handle = pointer.get(0);
		}
	}

	private static int filter(FilterMode mode) {
		return mode == FilterMode.LINEAR ? VK_FILTER_LINEAR : VK_FILTER_NEAREST;
	}

	private static int address(AddressMode mode) {
		return mode == AddressMode.REPEAT ? VK_SAMPLER_ADDRESS_MODE_REPEAT : VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
	}

	@Override public AddressMode getAddressModeU() { return u; }
	@Override public AddressMode getAddressModeV() { return v; }
	@Override public FilterMode getMinFilter() { return min; }
	@Override public FilterMode getMagFilter() { return mag; }
	@Override public int getMaxAnisotropy() { return anisotropy; }
	@Override public OptionalDouble getMaxLod() { return maxLod; }

	boolean isClosed() {
		return closed;
	}

	@Override
	public void close() {
		if (closed) return;
		closed = true;
		gpu.later(() -> vkDestroySampler(gpu.device, handle, null));
	}
}
