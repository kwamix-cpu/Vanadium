package com.vanadium.render.vulkan;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.vanadium.VanadiumCommon;
import net.fabricmc.loader.api.FabricLoader;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Decides whether the game starts on Vulkan. */
public final class Vulkan {
	private static final Logger LOGGER = VkGpu.LOGGER;
	/** Mods that draw with OpenGL themselves, or replace the renderer. */
	private static final List<String> NEED_OPENGL = List.of("sodium", "iris", "oculus", "vulkanmod", "canvas", "nvidium", "distanthorizons", "voxy",
		"flashback", "replaymod", "axiom", "physicsmod", "optifabric", "acceleratedrendering", "veil", "satin");

	private static boolean active;
	private static int maxUniformBlock;
	private static boolean vsync = true;
	static @Nullable VulkanDeviceBase device;

	private Vulkan() {}

	/** Whether the game draws with Vulkan. Decided before its window opens. */
	public static boolean active() {
		return active;
	}

	public static int maxUniformBlock() {
		return maxUniformBlock;
	}

	/** For the version whose renderer has no calls for these. */
	public static void setVsync(boolean enabled) {
		vsync = enabled;
		if (device != null) device.setVsync(enabled);
	}

	static boolean vsync() {
		return vsync;
	}

	public static void present() {
		if (device != null) device.presentFrame();
	}

	/** For contents that are drawn once, right after this. False on OpenGL. */
	public static boolean lend(GpuBuffer target, ByteBuffer data) {
		if (!active || !(target instanceof VulkanBuffer buffer)) return false;
		buffer.lend(data);
		return true;
	}

	/** Whether Vulkan may still be chosen, or was. */
	public static boolean wanted() {
		return VanadiumCommon.config().vulkanRenderer && blocker() == null;
	}

	/** The mod that keeps Vulkan off, or null. */
	public static @Nullable String blocker() {
		for (String id : NEED_OPENGL) {
			var mod = FabricLoader.getInstance().getModContainer(id);
			if (mod.isPresent()) return mod.get().getMetadata().getName();
		}
		return null;
	}

	/** Called once, when GLFW is ready and before the game makes its window. */
	public static boolean choose() {
		active = false;
		if (!VanadiumCommon.config().vulkanRenderer) {
			LOGGER.info("Vulkan is switched off in Vanadium's settings; using OpenGL");
			return false;
		}
		String blocker = blocker();
		if (blocker != null) {
			LOGGER.info("{} draws with OpenGL; Vulkan stands down", blocker);
			return false;
		}
		if (Files.exists(marker())) {
			finished();
			VanadiumCommon.config().vulkanRenderer = false;
			VanadiumCommon.saveConfig();
			LOGGER.warn("The game stopped while it was starting on Vulkan last time; using OpenGL. Switch Vulkan on again in Vanadium's settings");
			return false;
		}
		// The game cannot go back to OpenGL once its window is made for Vulkan, so a hidden one finds out first.
		// On some versions the game takes any window error for a crash.
		GLFWErrorCallback errors = GLFW.glfwSetErrorCallback(null);
		GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_NO_API);
		GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
		long window = 0L;
		try {
			Files.createDirectories(marker().getParent());
			Files.writeString(marker(), "Vanadium removes this file once Vulkan has drawn a few seconds.\n");
			window = GLFW.glfwCreateWindow(64, 64, "Vanadium", 0L, 0L);
			if (window == 0L) throw new VulkanUnavailable("No window for Vulkan");
			VkGpu gpu = new VkGpu(window);
			maxUniformBlock = (int) Math.min(Integer.MAX_VALUE, gpu.maxUniformRange & 0xFFFFFFFFL);
			gpu.dispose();
			active = true;
		} catch (VulkanUnavailable | IOException | RuntimeException | LinkageError e) {
			finished();
			LOGGER.info("Vulkan is not available, using OpenGL: {}", e.getMessage() == null ? e.toString() : e.getMessage());
		} finally {
			if (window != 0L) GLFW.glfwDestroyWindow(window);
			GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_OPENGL_API);
			GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_TRUE);
			GLFW.glfwSetErrorCallback(errors);
		}
		return active;
	}

	/** The first frames have been shown. */
	static void started() {
		finished();
	}

	private static void finished() {
		try {
			Files.deleteIfExists(marker());
		} catch (IOException e) {
			LOGGER.warn("Couldn't remove {}", marker(), e);
		}
	}

	private static Path marker() {
		return FabricLoader.getInstance().getConfigDir().resolve("vanadium-vulkan-starting.txt");
	}
}
