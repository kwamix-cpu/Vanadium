package com.vanadium.render.backend;

import com.mojang.blaze3d.opengl.GlSampler;
import com.mojang.blaze3d.opengl.GlTextureView;
import com.mojang.blaze3d.vulkan.VulkanGpuSampler;
import com.mojang.blaze3d.vulkan.VulkanGpuTextureView;

public final class RenderPassTextureBinding {
	private RenderPassTextureBinding() {}

	public interface OpenGl {
		GlTextureView vanadium$view();
		GlSampler vanadium$sampler();
	}

	public interface Vulkan {
		VulkanGpuTextureView vanadium$view();
		VulkanGpuSampler vanadium$sampler();
	}
}
