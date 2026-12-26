package com.vanadium.render.backend;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.render.BufferViewCache;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.vulkan.VulkanGpuBuffer;

public interface VulkanBufferViews {
	BufferViewCache vanadium$bufferViews();

	static BufferViewCache cacheFor(GpuBufferSlice slice, long handle) {
		if (VanadiumCommon.config().backendVulkanBufferViewCache
				&& slice.buffer() instanceof VulkanGpuBuffer.Direct buffer
				&& buffer instanceof VulkanBufferViews owner && !buffer.isClosed() && handle == buffer.vkBuffer()) {
			return owner.vanadium$bufferViews();
		}
		return null;
	}
}
