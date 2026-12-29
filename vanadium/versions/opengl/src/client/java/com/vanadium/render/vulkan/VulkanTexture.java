package com.vanadium.render.vulkan;

import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkImageViewCreateInfo;

import static org.lwjgl.vulkan.VK12.*;

/** An image that is always in the general layout. */
final class VulkanTexture extends GpuTexture implements VulkanResource {
	private final VkGpu gpu;
	final long image;
	private final long allocation;
	final int format, aspect, layers;
	/** The levels the image really has. OpenGL also takes more than its size allows. */
	final int levels;
	/** For drawing into a level. Most textures never need it. */
	private final long[] targets;
	private int views;
	private long used, filled;
	private boolean closed;

	VulkanTexture(VkGpu gpu, int usage, String label, TextureFormat format, int width, int height, int depthOrLayers, int mipLevels) {
		super(usage, label, format, width, height, depthOrLayers, mipLevels);
		this.gpu = gpu;
		this.format = format(format);
		levels = Math.min(mipLevels, 32 - Integer.numberOfLeadingZeros(Math.max(width, height)));
		targets = new long[levels];
		boolean cube = (usage & USAGE_CUBEMAP_COMPATIBLE) != 0;
		layers = cube ? 6 : 1;
		boolean depth = format.hasDepthAspect();
		aspect = depth ? VK_IMAGE_ASPECT_DEPTH_BIT : VK_IMAGE_ASPECT_COLOR_BIT;
		int flags = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
		if ((usage & USAGE_RENDER_ATTACHMENT) != 0) flags |= depth ? VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT : VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkImageCreateInfo.calloc(stack).sType$Default().flags(cube ? VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT : 0)
				.imageType(VK_IMAGE_TYPE_2D).format(this.format).mipLevels(levels).arrayLayers(layers)
				.samples(VK_SAMPLE_COUNT_1_BIT).tiling(VK_IMAGE_TILING_OPTIMAL).usage(flags)
				.sharingMode(VK_SHARING_MODE_EXCLUSIVE).initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
			info.extent().set(width, height, 1);
			var memory = VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO);
			// Screen-sized images get memory of their own, which some drivers draw into faster.
			if ((usage & USAGE_RENDER_ATTACHMENT) != 0 && width * height > 512 * 512) memory.flags(Vma.VMA_ALLOCATION_CREATE_DEDICATED_MEMORY_BIT);
			var handle = stack.mallocLong(1);
			var pointer = stack.mallocPointer(1);
			VkGpu.check(Vma.vmaCreateImage(gpu.allocator, info, memory, handle, pointer, null), "allocate a " + width + "x" + height + " texture for " + label);
			image = handle.get(0);
			allocation = pointer.get(0);
			var barrier = VkImageMemoryBarrier.calloc(1, stack);
			barrier.get(0).sType$Default().dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT)
				.oldLayout(VK_IMAGE_LAYOUT_UNDEFINED).newLayout(VK_IMAGE_LAYOUT_GENERAL)
				.srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).image(image)
				.subresourceRange().set(aspect, 0, levels, 0, layers);
			filled = gpu.nextValue();
			vkCmdPipelineBarrier(gpu.early(), VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, null, null, barrier);
		}
	}

	static int format(TextureFormat format) {
		return switch (format) {
			case RGBA8 -> VK_FORMAT_R8G8B8A8_UNORM;
			case RED8 -> VK_FORMAT_R8_UNORM;
			case RED8I -> VK_FORMAT_R8_SINT;
			case DEPTH32 -> VK_FORMAT_D32_SFLOAT;
		};
	}

	long view(int baseLevel, int levels, boolean whole) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkImageViewCreateInfo.calloc(stack).sType$Default().image(image).format(format)
				.viewType(whole && layers == 6 ? VK_IMAGE_VIEW_TYPE_CUBE : VK_IMAGE_VIEW_TYPE_2D);
			int first = Math.min(baseLevel, this.levels - 1);
			info.subresourceRange().set(aspect, first, Math.min(levels, this.levels - first), 0, whole ? layers : 1);
			var handle = stack.mallocLong(1);
			VkGpu.check(vkCreateImageView(gpu.device, info, null, handle), "create a texture view");
			return handle.get(0);
		}
	}

	/** What a pass draws into. */
	long target(int level) {
		long known = targets[level];
		return known != 0L ? known : (targets[level] = view(level, 1, false));
	}

	void addView() {
		views++;
	}

	void removeView() {
		views--;
		if (closed && views == 0) destroy();
	}

	private void destroy() {
		gpu.later(() -> {
			for (long each : targets) if (each != 0L) vkDestroyImageView(gpu.device, each, null);
			Vma.vmaDestroyImage(gpu.allocator, image, allocation);
		});
	}

	@Override
	public long used() {
		return used;
	}

	@Override
	public void used(long submission) {
		used = submission;
	}

	@Override
	public long filled() {
		return filled;
	}

	@Override
	public void filled(long submission) {
		filled = submission;
	}

	@Override
	public boolean isClosed() {
		return closed;
	}

	@Override
	public void close() {
		if (closed) return;
		closed = true;
		if (views == 0) destroy();
	}
}
