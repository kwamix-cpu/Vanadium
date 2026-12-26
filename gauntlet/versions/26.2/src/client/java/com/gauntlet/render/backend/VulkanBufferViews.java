package com.gauntlet.render.backend;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.render.BufferViewCache;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.vulkan.VulkanGpuBuffer;

public interface VulkanBufferViews {
	BufferViewCache gauntlet$bufferViews();

	static BufferViewCache cacheFor(GpuBufferSlice slice, long handle) {
		if (GauntletCommon.config().backendVulkanBufferViewCache
				&& slice.buffer() instanceof VulkanGpuBuffer.Direct buffer
				&& buffer instanceof VulkanBufferViews owner && !buffer.isClosed() && handle == buffer.vkBuffer()) {
			return owner.gauntlet$bufferViews();
		}
		return null;
	}
}
