package com.vanadium.render.vulkan;

/**
 * Something the card reads or writes. It knows when it was last used, so that new contents for what this
 * submission has not touched yet can go ahead of it, instead of stopping the pass that is open.
 */
interface VulkanResource {
	/** The submission that used it last. */
	long used();

	void used(long submission);

	/** The submission that last wrote to it ahead of everything else. */
	long filled();

	void filled(long submission);
}
