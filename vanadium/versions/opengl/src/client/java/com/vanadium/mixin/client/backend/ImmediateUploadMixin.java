package com.vanadium.mixin.client.backend;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.vanadium.render.vulkan.Vulkan;
import java.nio.ByteBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Vertices that are drawn once do not interrupt the pass on Vulkan. */
@Mixin(VertexFormat.class)
abstract class ImmediateUploadMixin {
	@WrapOperation(method = "uploadToBuffer", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/systems/CommandEncoder;writeToBuffer(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Ljava/nio/ByteBuffer;)V"))
	private static void vanadium$drawnOnce(CommandEncoder encoder, GpuBufferSlice target, ByteBuffer data, Operation<Void> original) {
		if (!Vulkan.lend(target.buffer(), data)) original.call(encoder, target, data);
	}
}
