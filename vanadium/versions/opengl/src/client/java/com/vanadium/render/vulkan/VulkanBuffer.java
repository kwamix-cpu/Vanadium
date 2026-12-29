package com.vanadium.render.vulkan;

import com.mojang.blaze3d.buffers.GpuBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.VkBufferViewCreateInfo;

import java.nio.ByteBuffer;

import static org.lwjgl.vulkan.VK12.*;

/** Memory on the card. What the game maps stays mapped. */
final class VulkanBuffer extends GpuBuffer implements VulkanResource {
	private final VkGpu gpu;
	/** Where the contents are. Another buffer while they were handed over by {@link #lend}. */
	long handle, offset;
	private final long own;
	private long used, filled;
	private final long allocation;
	private final long address;
	private long view;
	private int viewFormat;
	private boolean closed;

	VulkanBuffer(VkGpu gpu, int usage, long size) {
		super(usage, size);
		this.gpu = gpu;
		int flags = VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT;
		if ((usage & USAGE_VERTEX) != 0) flags |= VK_BUFFER_USAGE_VERTEX_BUFFER_BIT;
		if ((usage & USAGE_INDEX) != 0) flags |= VK_BUFFER_USAGE_INDEX_BUFFER_BIT;
		if ((usage & USAGE_UNIFORM) != 0) flags |= VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT;
		if ((usage & USAGE_UNIFORM_TEXEL_BUFFER) != 0) flags |= VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT;
		boolean mapped = (usage & (USAGE_MAP_READ | USAGE_MAP_WRITE)) != 0;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VmaAllocationInfo.calloc(stack);
			long[] made = gpu.buffer(size, flags, mapped, (usage & USAGE_MAP_READ) != 0, info, stack);
			own = handle = made[0];
			allocation = made[1];
			address = mapped ? info.pMappedData() : 0L;
		}
	}

	MappedView map(long offset, long length) {
		if (closed) throw new IllegalStateException("Buffer already closed");
		if (address == 0L) throw new IllegalStateException("Buffer is not mappable");
		ByteBuffer data = MemoryUtil.memByteBuffer(address + offset, Math.toIntExact(length));
		return new MappedView() {
			@Override public ByteBuffer data() { return data; }
			@Override public void close() {}
		};
	}

	/** The first contents. */
	void fill(ByteBuffer data) {
		if (address != 0L) MemoryUtil.memCopy(MemoryUtil.memAddress(data), address, data.remaining());
		else {
			filled = gpu.nextValue();
			gpu.fill(own, data);
		}
	}

	/**
	 * Takes new contents that are drawn at once and then never again. The card reads them from where they
	 * are written, so draws that still need the old ones are not in the way.
	 */
	void lend(ByteBuffer data) {
		int bytes = data.remaining();
		MemoryUtil.memCopy(MemoryUtil.memAddress(data), gpu.stage(bytes), bytes);
		handle = gpu.stagedBuffer;
		offset = gpu.stagedOffset;
	}

	/** Back to its own memory, which is what a copy reads and writes. */
	long own() {
		handle = own;
		offset = 0L;
		return own;
	}

	/** The whole buffer as texels. */
	long texels(int format) {
		if (view != 0L && viewFormat == format) return view;
		if (view != 0L) destroyView();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var pointer = stack.mallocLong(1);
			VkGpu.check(vkCreateBufferView(gpu.device, VkBufferViewCreateInfo.calloc(stack).sType$Default().buffer(own).format(format)
				.range(VK_WHOLE_SIZE), null, pointer), "create a buffer view");
			viewFormat = format;
			return view = pointer.get(0);
		}
	}

	private void destroyView() {
		long old = view;
		view = 0L;
		gpu.later(() -> vkDestroyBufferView(gpu.device, old, null));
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
		if (view != 0L) destroyView();
		gpu.later(() -> Vma.vmaDestroyBuffer(gpu.allocator, own, allocation));
	}
}
