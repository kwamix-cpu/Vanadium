package com.vanadium.mixin.client.engine;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SkyRenderer.class)
public interface SkyRendererAccessor {
	@Accessor("renderTarget") RenderTarget vanadium$renderTarget();
	@Accessor("celestialsAtlas") TextureAtlas vanadium$celestialsAtlas();
	@Accessor("topSkyBuffer") GpuBuffer vanadium$topSkyBuffer();
	@Accessor("bottomSkyBuffer") GpuBuffer vanadium$bottomSkyBuffer();
	@Accessor("sunBuffer") GpuBuffer vanadium$sunBuffer();
	@Accessor("moonBuffer") GpuBuffer vanadium$moonBuffer();
	@Accessor("sunriseBuffer") GpuBuffer vanadium$sunriseBuffer();
	@Accessor("starBuffer") GpuBuffer vanadium$starBuffer();
	@Accessor("quadIndices") RenderSystem.AutoStorageIndexBuffer vanadium$quadIndices();
	@Accessor("starIndexCount") int vanadium$starIndexCount();
}
