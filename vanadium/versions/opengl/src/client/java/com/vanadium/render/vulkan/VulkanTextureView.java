package com.vanadium.render.vulkan;

import com.mojang.blaze3d.textures.GpuTextureView;

import static org.lwjgl.vulkan.VK12.*;

final class VulkanTextureView extends GpuTextureView {
	private final VkGpu gpu;
	final long handle;
	private boolean closed;

	VulkanTextureView(VkGpu gpu, VulkanTexture texture, int baseMipLevel, int mipLevels) {
		super(texture, baseMipLevel, mipLevels);
		this.gpu = gpu;
		handle = texture.view(baseMipLevel, mipLevels, true);
		texture.addView();
	}

	@Override
	public boolean isClosed() {
		return closed;
	}

	@Override
	public void close() {
		if (closed) return;
		closed = true;
		gpu.later(() -> vkDestroyImageView(gpu.device, handle, null));
		((VulkanTexture) texture()).removeView();
	}
}
