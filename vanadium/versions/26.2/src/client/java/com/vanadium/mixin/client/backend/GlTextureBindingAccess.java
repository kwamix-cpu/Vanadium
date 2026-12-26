package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.RenderPassTextureBinding;
import com.mojang.blaze3d.opengl.GlSampler;
import com.mojang.blaze3d.opengl.GlTextureView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "com.mojang.blaze3d.opengl.GlRenderPass$TextureViewAndSampler")
public interface GlTextureBindingAccess extends RenderPassTextureBinding.OpenGl {
	@Accessor("view") GlTextureView vanadium$view();
	@Accessor("sampler") GlSampler vanadium$sampler();
}
