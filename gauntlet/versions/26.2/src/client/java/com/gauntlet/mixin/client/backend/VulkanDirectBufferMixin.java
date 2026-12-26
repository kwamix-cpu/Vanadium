package com.gauntlet.mixin.client.backend;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.render.BufferViewCache;
import com.gauntlet.render.backend.PersistentUnmap;
import com.gauntlet.render.backend.VulkanBufferViews;
import com.gauntlet.render.backend.VulkanPersistentWriteAccess;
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

@Mixin(VulkanGpuBuffer.Direct.class)
abstract class VulkanDirectBufferMixin implements VulkanBufferViews, PersistentUnmap.Owner, VulkanPersistentWriteAccess {
	@Shadow @Final protected VulkanDevice device;
	@Shadow @Final private long vmaAllocation;
	@Shadow private int mappingRefCount;
	@Shadow public abstract boolean isClosed();

	@Unique private static final int GAUNTLET$RING_SLOTS = 256;
	@Unique private static final int GAUNTLET$RING_MASK = GAUNTLET$RING_SLOTS - 1;

	@Unique private BufferViewCache gauntlet$views;
	@Unique private long gauntlet$mappedPtr;
	@Unique private ByteBuffer gauntlet$cachedBuf;
	@Unique private long gauntlet$cachedOffset = -1L;
	@Unique private GpuBufferSlice gauntlet$cachedSlice;
	@Unique private long gauntlet$cachedSliceLen = -1L;
	// Lazily allocated 256-slot direct-mapped cache for ring buffers mapped at many aligned offsets.
	@Unique private long[] gauntlet$ringOffsets;
	@Unique private ByteBuffer[] gauntlet$ringBufs;
	@Unique private GpuBufferSlice[] gauntlet$ringSlices;
	@Unique private long[] gauntlet$ringSliceLens;

	@Unique
	private static int gauntlet$ringSlot(long offset) {
		// Bijection on 0..255 for 64B, 128B, and 256B uniform alignments simultaneously.
		return (int) (((offset >>> 6) ^ (offset >>> 14)) & GAUNTLET$RING_MASK);
	}

	// The allocation runs before super(), so the constructor-local pointer is stored at return.
	@WrapOperation(method = "<init>(Lcom/mojang/blaze3d/vulkan/VulkanDevice;Ljava/util/function/Supplier;IJZ)V",
		at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/util/vma/Vma;vmaCreateBuffer(JLorg/lwjgl/vulkan/VkBufferCreateInfo;"
			+ "Lorg/lwjgl/util/vma/VmaAllocationCreateInfo;Ljava/nio/LongBuffer;Lorg/lwjgl/PointerBuffer;"
			+ "Lorg/lwjgl/util/vma/VmaAllocationInfo;)I"))
	private static int gauntlet$createMappedBuffer(long allocator, VkBufferCreateInfo bufferInfo,
			VmaAllocationCreateInfo allocInfo, LongBuffer buffer, PointerBuffer allocation, VmaAllocationInfo outInfo,
			Operation<Integer> original, @Share("mappedPtr") LocalLongRef mappedPtr) {
		int flags = allocInfo.flags();
		// VMA's automatic memory selection requires a host access flag for mapped allocations.
		int hostAccess = Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT
			| Vma.VMA_ALLOCATION_CREATE_HOST_ACCESS_RANDOM_BIT;
		if (outInfo != null || (flags & hostAccess) == 0
				|| (allocInfo.requiredFlags() & VK12.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) == 0
				|| !GauntletCommon.config().backendVulkanModernGpu) {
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
	private void gauntlet$storeMappedPointer(CallbackInfo ci, @Share("mappedPtr") LocalLongRef mappedPtr) {
		gauntlet$mappedPtr = mappedPtr.get();
	}

	@Unique
	private ByteBuffer gauntlet$acquirePersistentBuffer(long offset, int len, long size) {
		if (mappingRefCount != 0) {
			return MemoryUtil.memByteBuffer(gauntlet$mappedPtr + offset, len);
		}
		if (gauntlet$ringOffsets != null) {
			int slot = gauntlet$ringSlot(offset);
			ByteBuffer cached = gauntlet$ringBufs[slot];
			if (cached != null && gauntlet$ringOffsets[slot] == offset && cached.capacity() >= len) {
				cached.clear();
				cached.limit(len);
				cached.order(ByteOrder.nativeOrder());
				return cached;
			}
			ByteBuffer wrapped = MemoryUtil.memByteBuffer(gauntlet$mappedPtr + offset, len);
			gauntlet$ringOffsets[slot] = offset;
			gauntlet$ringBufs[slot] = wrapped;
			gauntlet$ringSlices[slot] = null;
			gauntlet$ringSliceLens[slot] = -1L;
			return wrapped;
		}
		ByteBuffer cached = gauntlet$cachedBuf;
		if (cached != null && gauntlet$cachedOffset == offset && cached.capacity() >= len) {
			cached.clear();
			cached.limit(len);
			cached.order(ByteOrder.nativeOrder());
			return cached;
		}
		if (cached != null && gauntlet$cachedOffset != offset) {
			// Second distinct offset seen: promote to 256-slot direct-mapped cache for ring buffers.
			gauntlet$ringOffsets = new long[GAUNTLET$RING_SLOTS];
			Arrays.fill(gauntlet$ringOffsets, -1L);
			gauntlet$ringBufs = new ByteBuffer[GAUNTLET$RING_SLOTS];
			gauntlet$ringSlices = new GpuBufferSlice[GAUNTLET$RING_SLOTS];
			gauntlet$ringSliceLens = new long[GAUNTLET$RING_SLOTS];
			int prevSlot = gauntlet$ringSlot(gauntlet$cachedOffset);
			gauntlet$ringOffsets[prevSlot] = gauntlet$cachedOffset;
			gauntlet$ringBufs[prevSlot] = cached;
			gauntlet$ringSlices[prevSlot] = gauntlet$cachedSlice;
			gauntlet$ringSliceLens[prevSlot] = gauntlet$cachedSliceLen;
			gauntlet$cachedBuf = null;
			gauntlet$cachedSlice = null;
			gauntlet$cachedOffset = -1L;
			gauntlet$cachedSliceLen = -1L;

			int slot = gauntlet$ringSlot(offset);
			ByteBuffer wrapped = MemoryUtil.memByteBuffer(gauntlet$mappedPtr + offset, len);
			gauntlet$ringOffsets[slot] = offset;
			gauntlet$ringBufs[slot] = wrapped;
			return wrapped;
		}
		// First map (often offset == 0): wrap entire buffer once for prefix reuse.
		int wrapLen = (offset == 0L && size <= Integer.MAX_VALUE) ? (int) size : len;
		ByteBuffer wrapped = MemoryUtil.memByteBuffer(gauntlet$mappedPtr + offset, wrapLen);
		wrapped.limit(len);
		gauntlet$cachedBuf = wrapped;
		gauntlet$cachedOffset = offset;
		gauntlet$cachedSlice = null;
		gauntlet$cachedSliceLen = -1L;
		return wrapped;
	}

	@Unique
	private GpuBufferSlice gauntlet$acquirePersistentSlice(VulkanGpuBuffer self, long offset, long length) {
		if (mappingRefCount != 0) {
			return self.slice(offset, length);
		}
		if (gauntlet$ringOffsets != null) {
			int slot = gauntlet$ringSlot(offset);
			GpuBufferSlice cachedSlice = gauntlet$ringSlices[slot];
			if (cachedSlice != null && gauntlet$ringOffsets[slot] == offset && gauntlet$ringSliceLens[slot] == length) {
				return cachedSlice;
			}
			GpuBufferSlice slice = self.slice(offset, length);
			if (gauntlet$ringOffsets[slot] == offset) {
				gauntlet$ringSlices[slot] = slice;
				gauntlet$ringSliceLens[slot] = length;
			}
			return slice;
		}
		if (gauntlet$cachedOffset == offset) {
			GpuBufferSlice cachedSlice = gauntlet$cachedSlice;
			if (cachedSlice != null && gauntlet$cachedSliceLen == length) {
				return cachedSlice;
			}
			GpuBufferSlice slice = self.slice(offset, length);
			gauntlet$cachedSlice = slice;
			gauntlet$cachedSliceLen = length;
			return slice;
		}
		return self.slice(offset, length);
	}

	@Override
	public @Nullable ByteBuffer gauntlet$borrowPersistentWrite(long offset, long length) {
		if (gauntlet$mappedPtr == 0L || isClosed()) {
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
		ByteBuffer data = gauntlet$acquirePersistentBuffer(offset, (int) length, size);
		mappingRefCount++;
		return data;
	}

	@Override
	public void gauntlet$releasePersistentWrite() {
		mappingRefCount--;
	}

	/**
	 * @author Gauntlet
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
		if (gauntlet$mappedPtr != 0L) {
			int len = (int) length;
			ByteBuffer data = gauntlet$acquirePersistentBuffer(offset, len, size);
			GpuBufferSlice slice = gauntlet$acquirePersistentSlice(self, offset, length);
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
	public void gauntlet$decMapRef() {
		mappingRefCount--;
	}

	@Override
	public BufferViewCache gauntlet$bufferViews() {
		if (gauntlet$views == null) {
			gauntlet$views = new BufferViewCache(16);
		}
		return gauntlet$views;
	}

	@Inject(method = "destroy", at = @At("HEAD"))
	private void gauntlet$destroyViews(CallbackInfo ci) {
		gauntlet$mappedPtr = 0L;
		gauntlet$cachedBuf = null;
		gauntlet$cachedOffset = -1L;
		gauntlet$cachedSlice = null;
		gauntlet$cachedSliceLen = -1L;
		gauntlet$ringOffsets = null;
		gauntlet$ringBufs = null;
		gauntlet$ringSlices = null;
		gauntlet$ringSliceLens = null;
		// close() queues this destroy() after submitted users retire. Views must die before the VkBuffer.
		if (gauntlet$views != null) {
			VkDevice nativeDevice = device.vkDevice();
			gauntlet$views.destroyAll(view -> vkDestroyBufferView(nativeDevice, view, null));
			gauntlet$views = null;
		}
	}
}
