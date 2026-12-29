package com.vanadium.render.vulkan;

/** A Vulkan call that failed, with the code the driver gave. */
final class VulkanFailure extends RuntimeException {
	final int code;

	VulkanFailure(int code, String what) {
		super("Vulkan could not " + what + ": " + switch (code) {
			case -1 -> "out of memory";
			case -2 -> "out of video memory";
			case -3 -> "initialization failed";
			case -4 -> "the graphics driver was reset";
			case -7 -> "a needed extension is missing";
			case -8 -> "a needed feature is missing";
			case -9 -> "the driver is not compatible";
			case -1000000000 -> "the window surface was lost";
			case -1000001004 -> "the window changed";
			default -> "error " + code;
		});
		this.code = code;
	}
}
