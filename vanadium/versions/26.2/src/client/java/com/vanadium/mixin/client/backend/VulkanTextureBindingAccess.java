package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.RenderPassTextureBinding;
import com.mojang.blaze3d.vulkan.VulkanGpuSampler;
import com.mojang.blaze3d.vulkan.VulkanGpuTextureView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "com.mojang.blaze3d.vulkan.VulkanRenderPass$TextureViewAndSampler")
public interface VulkanTextureBindingAccess extends RenderPassTextureBinding.Vulkan {
	@Accessor("view") VulkanGpuTextureView vanadium$view();
	@Accessor("sampler") VulkanGpuSampler vanadium$sampler();
}
