package com.vanadium.render.vulkan;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.IntBuffer;

import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK12.*;

/** The images the window shows. */
final class VulkanPresenter {
	private static final int ACQUIRES = 4;
	/** After this many the driver has shown that it works. */
	private static final int SAFE_FRAMES = 200;

	private final VkGpu gpu;
	private final long window;
	private long swapchain;
	private long[] images = {}, rendered = {};
	private final long[] acquired = new long[ACQUIRES];
	private int acquire;
	private int width, height;
	/** The window size the images were made for. */
	private int askedWidth, askedHeight;
	private int mode = -1;
	private boolean vsync = true, stale = true;
	private int shown;
	/** The image this frame goes to, or -1. */
	private int image = -1;

	VulkanPresenter(VkGpu gpu, long window) {
		this.gpu = gpu;
		this.window = window;
		for (int i = 0; i < ACQUIRES; i++) acquired[i] = semaphore();
	}

	void setVsync(boolean enabled) {
		if (vsync == enabled) return;
		vsync = enabled;
		stale = true;
	}

	private long semaphore() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var pointer = stack.mallocLong(1);
			VkGpu.check(vkCreateSemaphore(gpu.device, VkSemaphoreCreateInfo.calloc(stack).sType$Default(), null, pointer), "create a semaphore");
			return pointer.get(0);
		}
	}

	/** Copies the finished picture to the window. Its first row is the lowest one, as in OpenGL. */
	void blit(VulkanTexture source, int level) {
		if (image >= 0) return;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			IntBuffer w = stack.mallocInt(1), h = stack.mallocInt(1);
			GLFW.glfwGetFramebufferSize(window, w, h);
			if (w.get(0) == 0 || h.get(0) == 0) return;
			if (stale || w.get(0) != askedWidth || h.get(0) != askedHeight) create(w.get(0), h.get(0), stack);
			if (swapchain == 0L) return;
			IntBuffer index = stack.mallocInt(1);
			long signal = acquired[acquire];
			int result = vkAcquireNextImageKHR(gpu.device, swapchain, -1L, signal, VK_NULL_HANDLE, index);
			if (result == VK_ERROR_OUT_OF_DATE_KHR) {
				create(w.get(0), h.get(0), stack);
				if (swapchain == 0L) return;
				result = vkAcquireNextImageKHR(gpu.device, swapchain, -1L, signal, VK_NULL_HANDLE, index);
				if (result == VK_ERROR_OUT_OF_DATE_KHR) {
					stale = true;
					return;
				}
			}
			VkGpu.check(result, "get the next window image");
			if (result == VK_SUBOPTIMAL_KHR) stale = true;
			image = index.get(0);

			VkCommandBuffer commands = gpu.transfer(source, null);
			layout(commands, images[image], VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0, VK_ACCESS_TRANSFER_WRITE_BIT,
				VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, stack);
			int sw = source.getWidth(level), sh = source.getHeight(level);
			var region = VkImageBlit.calloc(1, stack);
			region.get(0).srcSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, level, 0, 1);
			region.get(0).dstSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
			region.get(0).srcOffsets(0).set(0, sh, 0);
			region.get(0).srcOffsets(1).set(sw, 0, 1);
			region.get(0).dstOffsets(1).set(width, height, 1);
			vkCmdBlitImage(commands, source.image, VK_IMAGE_LAYOUT_GENERAL, images[image], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region, VK_FILTER_NEAREST);
			layout(commands, images[image], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_ACCESS_TRANSFER_WRITE_BIT, 0,
				VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, stack);
		}
	}

	private static void layout(VkCommandBuffer commands, long image, int from, int to, int source, int target, int before, int after, MemoryStack stack) {
		var barrier = VkImageMemoryBarrier.calloc(1, stack);
		barrier.get(0).sType$Default().srcAccessMask(source).dstAccessMask(target).oldLayout(from).newLayout(to)
			.srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).image(image)
			.subresourceRange().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1);
		vkCmdPipelineBarrier(commands, before, after, 0, null, null, barrier);
	}

	/** Submits the frame and shows it. */
	void present() {
		int shown = image;
		image = -1;
		if (shown < 0) {
			gpu.submit(0L, 0L);
			gpu.endFrame();
			return;
		}
		gpu.submit(acquired[acquire], rendered[shown]);
		acquire = (acquire + 1) % ACQUIRES;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkPresentInfoKHR.calloc(stack).sType$Default().pWaitSemaphores(stack.longs(rendered[shown]))
				.swapchainCount(1).pSwapchains(stack.longs(swapchain)).pImageIndices(stack.ints(shown));
			int result = vkQueuePresentKHR(gpu.queue, info);
			if (result == VK_ERROR_OUT_OF_DATE_KHR || result == VK_SUBOPTIMAL_KHR) stale = true;
			else VkGpu.check(result, "show the frame");
		}
		if (this.shown < SAFE_FRAMES && ++this.shown == SAFE_FRAMES) Vulkan.started();
		gpu.endFrame();
	}

	private void create(int wantedWidth, int wantedHeight, MemoryStack stack) {
		gpu.idle();
		var abilities = VkSurfaceCapabilitiesKHR.calloc(stack);
		VkGpu.check(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(gpu.physical, gpu.surface, abilities), "read the window's size");
		int w = abilities.currentExtent().width(), h = abilities.currentExtent().height();
		if (w == -1) {
			w = Math.clamp(wantedWidth, abilities.minImageExtent().width(), abilities.maxImageExtent().width());
			h = Math.clamp(wantedHeight, abilities.minImageExtent().height(), abilities.maxImageExtent().height());
		}
		long old = swapchain;
		if (w == 0 || h == 0) return;
		int count = Math.max(3, abilities.minImageCount() + 1);
		if (abilities.maxImageCount() > 0) count = Math.min(count, abilities.maxImageCount());
		int[] format = format(stack);
		int chosen = mode(stack);
		if (chosen != mode) {
			mode = chosen;
			VkGpu.LOGGER.info("Frames are shown {}", switch (chosen) {
				case VK_PRESENT_MODE_IMMEDIATE_KHR -> "at once";
				case VK_PRESENT_MODE_MAILBOX_KHR -> "at once, without tearing";
				default -> vsync ? "with VSync" : "with VSync, as the driver offers nothing else";
			});
		}
		var info = VkSwapchainCreateInfoKHR.calloc(stack).sType$Default().surface(gpu.surface).minImageCount(count)
			.imageFormat(format[0]).imageColorSpace(format[1]).imageArrayLayers(1).imageUsage(VK_IMAGE_USAGE_TRANSFER_DST_BIT)
			.imageSharingMode(VK_SHARING_MODE_EXCLUSIVE).preTransform(abilities.currentTransform())
			.compositeAlpha((abilities.supportedCompositeAlpha() & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) != 0
				? VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR : VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR)
			.presentMode(chosen).clipped(true).oldSwapchain(old);
		info.imageExtent().set(w, h);
		var pointer = stack.mallocLong(1);
		int result = vkCreateSwapchainKHR(gpu.device, info, null, pointer);
		destroy(old);
		VkGpu.check(result, "create the window images");
		swapchain = pointer.get(0);
		var amount = stack.mallocInt(1);
		vkGetSwapchainImagesKHR(gpu.device, swapchain, amount, null);
		var handles = stack.mallocLong(amount.get(0));
		vkGetSwapchainImagesKHR(gpu.device, swapchain, amount, handles);
		images = new long[amount.get(0)];
		rendered = new long[images.length];
		for (int i = 0; i < images.length; i++) {
			images[i] = handles.get(i);
			rendered[i] = semaphore();
		}
		width = w;
		height = h;
		askedWidth = wantedWidth;
		askedHeight = wantedHeight;
		stale = false;
	}

	private int[] format(MemoryStack stack) {
		var count = stack.mallocInt(1);
		vkGetPhysicalDeviceSurfaceFormatsKHR(gpu.physical, gpu.surface, count, null);
		var formats = VkSurfaceFormatKHR.calloc(count.get(0), stack);
		vkGetPhysicalDeviceSurfaceFormatsKHR(gpu.physical, gpu.surface, count, formats);
		for (int i = 0; i < formats.capacity(); i++) {
			int format = formats.get(i).format();
			if ((format == VK_FORMAT_B8G8R8A8_UNORM || format == VK_FORMAT_R8G8B8A8_UNORM) && formats.get(i).colorSpace() == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
				return new int[] {format, formats.get(i).colorSpace()};
			}
		}
		return new int[] {formats.get(0).format(), formats.get(0).colorSpace()};
	}

	/** Without VSync, new frames replace waiting ones at once if the driver can. */
	private int mode(MemoryStack stack) {
		if (vsync) return VK_PRESENT_MODE_FIFO_KHR;
		var count = stack.mallocInt(1);
		vkGetPhysicalDeviceSurfacePresentModesKHR(gpu.physical, gpu.surface, count, null);
		var modes = stack.mallocInt(count.get(0));
		vkGetPhysicalDeviceSurfacePresentModesKHR(gpu.physical, gpu.surface, count, modes);
		boolean mailbox = false;
		for (int i = 0; i < modes.limit(); i++) {
			if (modes.get(i) == VK_PRESENT_MODE_IMMEDIATE_KHR) return VK_PRESENT_MODE_IMMEDIATE_KHR;
			mailbox |= modes.get(i) == VK_PRESENT_MODE_MAILBOX_KHR;
		}
		return mailbox ? VK_PRESENT_MODE_MAILBOX_KHR : VK_PRESENT_MODE_FIFO_KHR;
	}

	private void destroy(long old) {
		if (old == 0L) return;
		for (long each : rendered) vkDestroySemaphore(gpu.device, each, null);
		vkDestroySwapchainKHR(gpu.device, old, null);
		swapchain = 0L;
	}

	void close() {
		gpu.idle();
		destroy(swapchain);
		for (long each : acquired) vkDestroySemaphore(gpu.device, each, null);
	}
}
