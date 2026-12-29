package com.vanadium.mixin.client.backend;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.vanadium.render.vulkan.Vulkan;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lines have vertices of 23 bytes here, which puts most of their numbers across the borders that Vulkan
 * needs them to start at. One byte more, and all of them fit. The game writes to where the format says.
 */
@Mixin(VertexFormat.Builder.class)
abstract class VertexFormatAlignMixin {
	@Shadow private int offset;

	@Inject(method = "add", at = @At("HEAD"))
	private void vanadium$align(String name, VertexFormatElement element, CallbackInfoReturnable<VertexFormat.Builder> cir) {
		int size = element.type().size();
		if (offset % size != 0 && Vulkan.wanted()) offset += size - offset % size;
	}
}
