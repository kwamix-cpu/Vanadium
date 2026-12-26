package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.StagedVertexBufferRetainAccess;
import com.mojang.blaze3d.systems.GpuDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(targets = "net.minecraft.client.renderer.StagedVertexBuffer$GpuBufferPool")
public interface StagedVertexBufferPoolEndFrameMixin extends StagedVertexBufferRetainAccess.PoolEndFrame {
	@Override
	@Invoker("endFrame")
	void vanadium$endFrame(GpuDevice device);
}
