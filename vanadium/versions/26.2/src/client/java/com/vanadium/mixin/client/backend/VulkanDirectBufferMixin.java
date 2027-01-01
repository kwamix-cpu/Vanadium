package com.vanadium.mixin.client.backend;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.render.BufferViewCache;
import com.vanadium.render.backend.PersistentUnmap;
import com.vanadium.render.backend.VulkanBufferViews;
import com.vanadium.render.backend.VulkanPersistentWriteAccess;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalLongRef;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import com.mojang.blaze3d.vulkan.VulkanGpuBuffer;
import com.mojang.blaze3d.vulkan.VulkanUtils;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.LongBuffer;
import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static org.lwjgl.vulkan.VK12.vkDestroyBufferView;

@Mixin(value = VulkanGpuBuffer.Direct.class, priority = 500)
abstract class VulkanDirectBufferMixin implements VulkanBufferViews, PersistentUnmap.Owner, VulkanPersistentWriteAccess {
	@Shadow @Final protected VulkanDevice device;
	@Shadow @Final private long vmaAllocation;
	@Shadow private int mappingRefCount;
	@Shadow public abstract boolean isClosed();

	@Unique private static final int VANADIUM$RING_SLOTS = 256;
	@Unique private static final int VANADIUM$RING_MASK = VANADIUM$RING_SLOTS - 1;

	@Unique private BufferViewCache vanadium$views;
	@Unique private long vanadium$mappedPtr;
	@Unique private ByteBuffer vanadium$cachedBuf;
	@Unique private long vanadium$cachedOffset = -1L;
	@Unique private GpuBufferSlice vanadium$cachedSlice;
	@Unique private long vanadium$cachedSliceLen = -1L;
	// Lazily allocated 256-slot direct-mapped cache for ring buffers mapped at many aligned offsets.
	@Unique private long[] vanadium$ringOffsets;
	@Unique private ByteBuffer[] vanadium$ringBufs;
	@Unique private GpuBufferSlice[] vanadium$ringSlices;
	@Unique private long[] vanadium$ringSliceLens;

	@Unique
	private static int vanadium$ringSlot(long offset) {
		// Bijection on 0..255 for 64B, 128B, and 256B uniform alignments simultaneously.
		return (int) (((offset >>> 6) ^ (offset >>> 14)) & VANADIUM$RING_MASK);
	}

	// The allocation runs before super(), so the constructor-local pointer is stored at return.
	@WrapOperation(method = "<init>(Lcom/mojang/blaze3d/vulkan/VulkanDevice;Ljava/util/function/Supplier;IJZ)V",
		at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/util/vma/Vma;vmaCreateBuffer(JLorg/lwjgl/vulkan/VkBufferCreateInfo;"
			+ "Lorg/lwjgl/util/vma/VmaAllocationCreateInfo;Ljava/nio/LongBuffer;Lorg/lwjgl/PointerBuffer;"
			+ "Lorg/lwjgl/util/vma/VmaAllocationInfo;)I"))
	private static int vanadium$createMappedBuffer(long allocator, VkBufferCreateInfo bufferInfo,
			VmaAllocationCreateInfo allocInfo, LongBuffer buffer, PointerBuffer allocation, VmaAllocationInfo outInfo,
			Operation<Integer> original, @Share("mappedPtr") LocalLongRef mappedPtr) {
		int flags = allocInfo.flags();
		// VMA's automatic memory selection requires a host access flag for mapped allocations.
		int hostAccess = Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT
			| Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_RANDOM_BIT;
		if (outInfo != null || (flags & hostAccess) == 0
				|| (allocInfo.requiredFlags() & VK12.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) == 0
				|| !VanadiumCommon.config().backendVulkanModernGpu) {
			return original.call(allocator, bufferInfo, allocInfo, buffer, allocation, outInfo);
		}
		allocInfo.flags(flags | Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VmaAllocationInfo info = VmaAllocationInfo.calloc(stack);
			int result = original.call(allocator, bufferInfo, allocInfo, buffer, allocation, info);
			if (result == VK12.VK_SUCCESS) {
				mappedPtr.set(info.pMappedData());
			}
			return result;
		}
	}

	@Inject(method = "<init>(Lcom/mojang/blaze3d/vulkan/VulkanDevice;Ljava/util/function/Supplier;IJZ)V",
		at = @At("RETURN"))
	private void vanadium$storeMappedPointer(CallbackInfo ci, @Share("mappedPtr") LocalLongRef mappedPtr) {
		vanadium$mappedPtr = mappedPtr.get();
	}

	@Unique
	private ByteBuffer vanadium$acquirePersistentBuffer(long offset, int len, long size) {
		if (mappingRefCount != 0) {
			return MemoryUtil.memByteBuffer(vanadium$mappedPtr + offset, len);
		}
		if (vanadium$ringOffsets != null) {
			int slot = vanadium$ringSlot(offset);
			ByteBuffer cached = vanadium$ringBufs[slot];
			if (cached != null && vanadium$ringOffsets[slot] == offset && cached.capacity() >= len) {
				cached.clear();
				cached.limit(len);
				cached.order(ByteOrder.nativeOrder());
				return cached;
			}
			ByteBuffer wrapped = MemoryUtil.memByteBuffer(vanadium$mappedPtr + offset, len);
			vanadium$ringOffsets[slot] = offset;
			vanadium$ringBufs[slot] = wrapped;
			vanadium$ringSlices[slot] = null;
			vanadium$ringSliceLens[slot] = -1L;
			return wrapped;
		}
		ByteBuffer cached = vanadium$cachedBuf;
		if (cached != null && vanadium$cachedOffset == offset && cached.capacity() >= len) {
			cached.clear();
			cached.limit(len);
			cached.order(ByteOrder.nativeOrder());
			return cached;
		}
		if (cached != null && vanadium$cachedOffset != offset) {
			// Second distinct offset seen: promote to 256-slot direct-mapped cache for ring buffers.
			vanadium$ringOffsets = new long[VANADIUM$RING_SLOTS];
			Arrays.fill(vanadium$ringOffsets, -1L);
			vanadium$ringBufs = new ByteBuffer[VANADIUM$RING_SLOTS];
			vanadium$ringSlices = new GpuBufferSlice[VANADIUM$RING_SLOTS];
			vanadium$ringSliceLens = new long[VANADIUM$RING_SLOTS];
			int prevSlot = vanadium$ringSlot(vanadium$cachedOffset);
			vanadium$ringOffsets[prevSlot] = vanadium$cachedOffset;
			vanadium$ringBufs[prevSlot] = cached;
			vanadium$ringSlices[prevSlot] = vanadium$cachedSlice;
			vanadium$ringSliceLens[prevSlot] = vanadium$cachedSliceLen;
			vanadium$cachedBuf = null;
			vanadium$cachedSlice = null;
			vanadium$cachedOffset = -1L;
			vanadium$cachedSliceLen = -1L;

			int slot = vanadium$ringSlot(offset);
			ByteBuffer wrapped = MemoryUtil.memByteBuffer(vanadium$mappedPtr + offset, len);
			vanadium$ringOffsets[slot] = offset;
			vanadium$ringBufs[slot] = wrapped;
			return wrapped;
		}
		// First map (often offset == 0): wrap entire buffer once for prefix reuse.
		int wrapLen = (offset == 0L && size <= Integer.MAX_VALUE) ? (int) size : len;
		ByteBuffer wrapped = MemoryUtil.memByteBuffer(vanadium$mappedPtr + offset, wrapLen);
		wrapped.limit(len);
		vanadium$cachedBuf = wrapped;
		vanadium$cachedOffset = offset;
		vanadium$cachedSlice = null;
		vanadium$cachedSliceLen = -1L;
		return wrapped;
	}

	@Unique
	private GpuBufferSlice vanadium$acquirePersistentSlice(VulkanGpuBuffer self, long offset, long length) {
		if (mappingRefCount != 0) {
			return self.slice(offset, length);
		}
		if (vanadium$ringOffsets != null) {
			int slot = vanadium$ringSlot(offset);
			GpuBufferSlice cachedSlice = vanadium$ringSlices[slot];
			if (cachedSlice != null && vanadium$ringOffsets[slot] == offset && vanadium$ringSliceLens[slot] == length) {
				return cachedSlice;
			}
			GpuBufferSlice slice = self.slice(offset, length);
			if (vanadium$ringOffsets[slot] == offset) {
				vanadium$ringSlices[slot] = slice;
				vanadium$ringSliceLens[slot] = length;
			}
			return slice;
		}
		if (vanadium$cachedOffset == offset) {
			GpuBufferSlice cachedSlice = vanadium$cachedSlice;
			if (cachedSlice != null && vanadium$cachedSliceLen == length) {
				return cachedSlice;
			}
			GpuBufferSlice slice = self.slice(offset, length);
			vanadium$cachedSlice = slice;
			vanadium$cachedSliceLen = length;
			return slice;
		}
		return self.slice(offset, length);
	}

	@Override
	public @Nullable ByteBuffer vanadium$borrowPersistentWrite(long offset, long length) {
		if (vanadium$mappedPtr == 0L || isClosed()) {
			return null;
		}
		VulkanGpuBuffer self = (VulkanGpuBuffer) (Object) this;
		if ((self.usage() & GpuBuffer.USAGE_MAP_WRITE) == 0) {
			return null;
		}
		long size = self.size();
		if (offset < 0L || length < 0L || length > Integer.MAX_VALUE || offset + length > size) {
			return null;
		}
		ByteBuffer data = vanadium$acquirePersistentBuffer(offset, (int) length, size);
		mappingRefCount++;
		return data;
	}

	@Override
	public void vanadium$releasePersistentWrite() {
		mappingRefCount--;
	}

	/**
	 * @author Vanadium
	 * @reason Direct overwrite eliminates per-map MixinExtras {@code @WrapMethod} {@code Operation}
	 *         lambda allocations (~1.9 MB / 6 s in uniform bursts) while keeping the exact vanilla
	 *         {@code vmaMapMemory} / {@code vmaUnmapMemory} path when the buffer is not persistently mapped.
	 */
	@Overwrite
	public GpuBufferSlice.MappedView map(long offset, long length, boolean read, boolean write) {
		if (isClosed()) {
			throw new IllegalStateException("Buffer already closed");
		}
		if (!read && !write) {
			throw new IllegalArgumentException("At least read or write must be true");
		}
		VulkanGpuBuffer self = (VulkanGpuBuffer) (Object) this;
		int usage = self.usage();
		if (read && (usage & GpuBuffer.USAGE_MAP_READ) == 0) {
			throw new IllegalStateException("Buffer is not readable");
		}
		if (write && (usage & GpuBuffer.USAGE_MAP_WRITE) == 0) {
			throw new IllegalStateException("Buffer is not writable");
		}
		long size = self.size();
		if (offset + length > size) {
			throw new IllegalArgumentException("Cannot map more data than this buffer can hold (attempting to map "
				+ length + " bytes at offset " + offset + " from " + size + " size buffer)");
		}
		if (length > Integer.MAX_VALUE) {
			throw new IllegalArgumentException("Mapping buffer slice larger than 2GB is not supported");
		}
		if (offset < 0 || length < 0) {
			throw new IllegalArgumentException("Offset or length must be positive integer values");
		}
		if (vanadium$mappedPtr != 0L) {
			int len = (int) length;
			ByteBuffer data = vanadium$acquirePersistentBuffer(offset, len, size);
			GpuBufferSlice slice = vanadium$acquirePersistentSlice(self, offset, length);
			mappingRefCount++;
			return new GpuBufferSlice.MappedView(slice, data, new PersistentUnmap(this));
		}
		mappingRefCount++;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			PointerBuffer pointer = stack.callocPointer(1);
			VulkanUtils.crashIfFailure(
				device,
				Vma.vmaMapMemory(device.vma(), vmaAllocation, pointer),
				"Failed to map buffer"
			);
			ByteBuffer data = MemoryUtil.memByteBuffer(pointer.get(0) + offset, (int) length);
			return new GpuBufferSlice.MappedView(self.slice(offset, length), data, new Runnable() {
				private boolean closed;

				@Override
				public void run() {
					if (this.closed) {
						return;
					}
					this.closed = true;
					mappingRefCount--;
					Vma.vmaUnmapMemory(device.vma(), vmaAllocation);
				}
			});
		}
	}

	@Override
	public void vanadium$decMapRef() {
		mappingRefCount--;
	}

	@Override
	public BufferViewCache vanadium$bufferViews() {
		if (vanadium$views == null) {
			vanadium$views = new BufferViewCache(16);
		}
		return vanadium$views;
	}

	@Inject(method = "destroy", at = @At("HEAD"))
	private void vanadium$destroyViews(CallbackInfo ci) {
		vanadium$mappedPtr = 0L;
		vanadium$cachedBuf = null;
		vanadium$cachedOffset = -1L;
		vanadium$cachedSlice = null;
		vanadium$cachedSliceLen = -1L;
		vanadium$ringOffsets = null;
		vanadium$ringBufs = null;
		vanadium$ringSlices = null;
		vanadium$ringSliceLens = null;
		// close() queues this destroy() after submitted users retire. Views must die before the VkBuffer.
		if (vanadium$views != null) {
			VkDevice nativeDevice = device.vkDevice();
			vanadium$views.destroyAll(view -> vkDestroyBufferView(nativeDevice, view, null));
			vanadium$views = null;
		}
	}
}
