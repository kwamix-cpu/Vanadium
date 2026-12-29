package com.vanadium.render.vulkan;

import com.mojang.blaze3d.GLFWErrorCapture;
import com.mojang.blaze3d.shaders.GpuDebugOptions;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.systems.BackendCreationException;
import com.mojang.blaze3d.systems.GpuBackend;
import com.mojang.blaze3d.systems.GpuDevice;
import org.lwjgl.glfw.GLFW;

/** Offered to the game ahead of OpenGL. */
public final class VulkanBackend implements GpuBackend {
	@Override
	public String getName() {
		return "Vulkan";
	}

	@Override
	public void setWindowHints() {
		GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
	}

	@Override
	public void handleWindowCreationErrors(GLFWErrorCapture.Error error) throws BackendCreationException {
		throw new BackendCreationException(error == null ? "Failed to create a window for Vulkan" : error.toString());
	}

	/** The game catches only its own exception, and then goes on with OpenGL. */
	@Override
	public GpuDevice createDevice(long window, ShaderSource source, GpuDebugOptions options) {
		try {
			return new GpuDevice(new VulkanDevice(window, source));
		} catch (VulkanUnavailable e) {
			throw VulkanBackend.<RuntimeException>unchecked(new BackendCreationException(e.getMessage()));
		}
	}

	@SuppressWarnings("unchecked")
	private static <E extends Throwable> E unchecked(Throwable failure) throws E {
		throw (E) failure;
	}
}
