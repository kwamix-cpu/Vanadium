package com.gauntlet.mixin.client.backend;

import com.gauntlet.render.backend.RenderPassTextureBinding;
import com.mojang.blaze3d.opengl.GlSampler;
import com.mojang.blaze3d.opengl.GlTextureView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "com.mojang.blaze3d.opengl.GlRenderPass$TextureViewAndSampler")
public interface GlTextureBindingAccess extends RenderPassTextureBinding.OpenGl {
	@Accessor("view") GlTextureView gauntlet$view();
	@Accessor("sampler") GlSampler gauntlet$sampler();
}
