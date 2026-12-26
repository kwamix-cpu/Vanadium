package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.GlWriteLease;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(StagedVertexBuffer.class)
abstract class StagedWriteLeaseMixin {
	@Redirect(method = "uploadDrawsToBuffers", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/buffers/GpuBufferSlice;map(ZZ)Lcom/mojang/blaze3d/buffers/GpuBufferSlice$MappedView;"))
	private GpuBufferSlice.MappedView vanadium$mapStagedWrite(GpuBufferSlice slice, boolean read, boolean write) {
		return GlWriteLease.map(slice, read, write);
	}
}
