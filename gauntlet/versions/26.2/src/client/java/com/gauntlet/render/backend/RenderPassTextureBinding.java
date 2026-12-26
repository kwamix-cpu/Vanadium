package com.gauntlet.render.backend;

import com.mojang.blaze3d.opengl.GlSampler;
import com.mojang.blaze3d.opengl.GlTextureView;
import com.mojang.blaze3d.vulkan.VulkanGpuSampler;
import com.mojang.blaze3d.vulkan.VulkanGpuTextureView;

public final class RenderPassTextureBinding {
	private RenderPassTextureBinding() {}

	public interface OpenGl {
		GlTextureView gauntlet$view();
		GlSampler gauntlet$sampler();
	}

	public interface Vulkan {
		VulkanGpuTextureView gauntlet$view();
		VulkanGpuSampler gauntlet$sampler();
	}
}
