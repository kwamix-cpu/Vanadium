package com.gauntlet.mixin.client.backend;

import com.gauntlet.render.backend.RenderPassTextureBinding;
import com.mojang.blaze3d.vulkan.VulkanGpuSampler;
import com.mojang.blaze3d.vulkan.VulkanGpuTextureView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "com.mojang.blaze3d.vulkan.VulkanRenderPass$TextureViewAndSampler")
public interface VulkanTextureBindingAccess extends RenderPassTextureBinding.Vulkan {
	@Accessor("view") VulkanGpuTextureView gauntlet$view();
	@Accessor("sampler") VulkanGpuSampler gauntlet$sampler();
}
