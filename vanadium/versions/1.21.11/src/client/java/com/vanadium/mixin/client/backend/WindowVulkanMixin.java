package com.vanadium.mixin.client.backend;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.Window;
import com.vanadium.render.vulkan.Vulkan;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Makes the game's window without OpenGL when Vulkan draws into it. */
@Mixin(Window.class)
abstract class WindowVulkanMixin {
	@WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J", remap = false))
	private long vanadium$windowForVulkan(int width, int height, CharSequence title, long monitor, long share, Operation<Long> original) {
		if (Vulkan.choose()) GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
		return original.call(width, height, title, monitor, share);
	}

	@WrapOperation(method = "updateVsync", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwSwapInterval(I)V", remap = false))
	private void vanadium$vulkanVsync(int interval, Operation<Void> original) {
		if (Vulkan.active()) Vulkan.setVsync(interval != 0);
		else original.call(interval);
	}
}
