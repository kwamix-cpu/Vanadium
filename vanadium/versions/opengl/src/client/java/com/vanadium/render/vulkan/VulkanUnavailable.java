package com.vanadium.render.vulkan;

/** Vulkan cannot be used on this PC, with the reason. The game then starts on OpenGL. */
public final class VulkanUnavailable extends Exception {
	VulkanUnavailable(String reason) {
		super(reason);
	}

	VulkanUnavailable(String reason, Throwable cause) {
		super(reason, cause);
	}
}
