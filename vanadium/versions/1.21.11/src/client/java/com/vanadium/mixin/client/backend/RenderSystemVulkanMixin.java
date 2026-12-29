package com.vanadium.mixin.client.backend;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.vanadium.render.vulkan.Vulkan;
import com.vanadium.render.vulkan.VulkanDevice;
import com.vanadium.render.vulkan.VulkanUnavailable;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Gives the game a Vulkan device in place of its OpenGL one, and shows the frames. */
@Mixin(RenderSystem.class)
abstract class RenderSystemVulkanMixin {
	@WrapOperation(method = "initRenderer", at = @At(value = "NEW", target = "com/mojang/blaze3d/opengl/GlDevice"))
	private static GlDevice vanadium$noOpenGl(long window, int debug, boolean sync, ShaderSource source, boolean labels, Operation<GlDevice> original) {
		return Vulkan.active() ? null : original.call(window, debug, sync, source, labels);
	}

	@WrapOperation(method = "initRenderer", at = @At(value = "FIELD", opcode = Opcodes.PUTSTATIC,
		target = "Lcom/mojang/blaze3d/systems/RenderSystem;DEVICE:Lcom/mojang/blaze3d/systems/GpuDevice;"))
	private static void vanadium$vulkanDevice(GpuDevice device, Operation<Void> original, @Local(argsOnly = true) long window, @Local(argsOnly = true) ShaderSource source) {
		if (Vulkan.active()) {
			try {
				device = new VulkanDevice(window, source);
			} catch (VulkanUnavailable e) {
				// It worked a moment ago. The next start uses OpenGL.
				throw new IllegalStateException("Vulkan stopped working: " + e.getMessage(), e);
			}
		}
		original.call(device);
	}

	@WrapOperation(method = "flipFrame", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwSwapBuffers(J)V", remap = false))
	private static void vanadium$showFrame(long window, Operation<Void> original) {
		if (Vulkan.active()) Vulkan.present();
		else original.call(window);
	}
}
