package com.vanadium.render.backend;

import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import java.util.function.Supplier;
import org.lwjgl.vulkan.VkCommandBuffer;

/**
 * Duck bridge mixed into {@code VulkanRenderPass} so {@code VK_EXT_mesh_shader} draws can execute
 * directly inside Blaze3D's terrain dynamic rendering pass without opening a second render pass.
 */
public interface VulkanRenderPassBridge {
	VulkanDevice vanadium$device();

	VulkanCommandEncoder vanadium$encoder();

	VkCommandBuffer vanadium$commandBuffer();

	boolean vanadium$hasDepth();

	/** Clears cached pipeline/descriptor state after a custom mesh-shader draw so subsequent Blaze3D draws rebind cleanly. */
	void vanadium$invalidateAfterExternalDraw();

	/** Returns false after an external draw invalidated the currently bound Vulkan pipeline. */
	default boolean vanadium$isPipelineValid() {
		return true;
	}

	/** Monotonic counter bumped on every external Vulkan draw (e.g. mesh shaders) inside this pass. */
	default int vanadium$externalDrawSeq() {
		return 0;
	}

	/** Vulkan {@code VkFormat} of color attachment 0 for this dynamic render pass, or 0 if unavailable. */
	default int vanadium$colorVkFormat() {
		return 0;
	}

	/** Vulkan {@code VkFormat} of the depth attachment for this dynamic render pass, or 0 if unavailable. */
	default int vanadium$depthVkFormat() {
		return 0;
	}

	/** Records dynamic rendering attachment formats when the render pass opens (used on 26.3). */
	default void vanadium$setAttachmentFormats(int colorVkFormat, int depthVkFormat) {}

	/** Returns true if this render pass has no open debug groups and can be lazily suspended for pass coalescing. */
	default boolean vanadium$canSuspend() {
		return false;
	}

	/** Resets per-pass bindings and scissor before reusing a suspended dynamic render pass. */
	default void vanadium$prepareForReuse() {}

	/** Returns pooled descriptor binding arrays when the encoder finishes this render pass. */
	void vanadium$releaseBindings();

	/** Returns true if this render pass can be parked in the encoder's 1-slot pool after close. */
	default boolean vanadium$canPool() {
		return false;
	}

	/** Clears per-pass bindings and nulls frame-scoped fields before parking in the encoder pool. */
	default void vanadium$parkForPool() {
		vanadium$releaseBindings();
	}

	/** Reinitializes a pooled render pass in place (fields + initial viewport/scissor commands). */
	default boolean vanadium$tryReinit(
		VulkanDevice device,
		VulkanCommandEncoder encoder,
		VkCommandBuffer commandBuffer,
		Object checkpointStorage,
		RenderPass.RenderArea renderArea,
		int outputWidth,
		int outputHeight,
		boolean hasDepth,
		Supplier<String> label
	) {
		return false;
	}
}
