package com.vanadium.mixin.client.backend;

import com.mojang.blaze3d.systems.GpuBackend;
import com.vanadium.render.vulkan.Vulkan;
import com.vanadium.render.vulkan.VulkanBackend;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Offers Vanadium's Vulkan renderer to the game ahead of OpenGL. */
@Mixin(Minecraft.class)
abstract class MinecraftVulkanMixin {
	@ModifyVariable(method = "<init>", at = @At("STORE"), ordinal = 0)
	private GpuBackend[] vanadium$vulkanFirst(GpuBackend[] backends) {
		if (!Vulkan.choose()) return backends;
		GpuBackend[] all = new GpuBackend[backends.length + 1];
		all[0] = new VulkanBackend();
		System.arraycopy(backends, 0, all, 1, backends.length);
		return all;
	}
}
