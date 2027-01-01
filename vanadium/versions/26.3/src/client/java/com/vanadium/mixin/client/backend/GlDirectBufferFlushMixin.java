package com.vanadium.mixin.client.backend;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.backend.MappedViewSlotIndex;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.backend.opengl.DirectStateAccess;
import com.mojang.renderpearl.backend.opengl.GlBuffer;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * MC 26.3 OpenGL {@code GlBuffer$Direct} allocation-free persistent-map reuse: vanilla's
 * {@code map(offset, length, read, write)} allocates a fresh {@code GpuBufferSlice} (183 MB/10s
 * in the wave8 OpenGL profile) and a fresh {@code MemoryUtil.memSlice} view (99.8 MB/10s of
 * {@code DirectByteBuffer}) on every call, even though persistently mapped buffers keep their
 * mapping for their whole lifetime. Render-thread maps of block-aligned ranges (the
 * {@code DynamicUniformStorage} uniform-write pattern) reuse a cached immutable
 * {@code GpuBufferSlice} and a cached {@code ByteBuffer} view of the same bytes instead. A view
 * slot is exclusively owned from {@code map} until its {@code MappedView} closes; overlapping or
 * nested maps of a busy slot fall back to fresh allocations, and every reused view is reset to
 * position 0, full limit and the mapping's order.
 *
 * <p>Unlike MC 26.2 this version never flushes (no {@code glFlushMappedBufferRange} call exists
 * in the 26.3 map/unmap path), so the vendor-specific flush handling of the 26.2 mixin is gone;
 * everything else follows the proven Wave 5B + 6B design. Validation order, exception messages,
 * and the {@code mappingRefCount} increment before the initial {@code glMapBufferRange} match
 * the 26.3 bytecode exactly.
 */
@Mixin(value = GlBuffer.Direct.class, priority = 500)
abstract class GlDirectBufferFlushMixin extends GlBuffer implements com.vanadium.render.backend.GlWriteLease {
	@Unique private static final int VANADIUM$MAX_CACHED_VIEWS = MappedViewSlotIndex.MAX_SLOTS;

	@Shadow @Final private DirectStateAccess dsa;
	@Shadow @Final protected int mappingFlags;
	@Shadow protected ByteBuffer mappedBuffer;

	/**
	 * Vanilla's private one-shot unmap. The stub body mirrors vanilla byte for byte so unit tests
	 * can run the full map/close cycle; Mixin discards it when the real method is present at
	 * apply time.
	 */
	@Shadow
	private void unmap() {
		if (--this.mappingRefCount == 0) {
			this.dsa.unmapBuffer(this.handle(), this.usage());
			this.mappedBuffer = null;
		}
	}

	// Render-thread-only view cache indexed by offset / length; see class javadoc.
	@Unique private static volatile Thread vanadium$renderThread;
	@Unique private GpuBufferSlice.MappedView[] vanadium$leases;
	@Unique private int vanadium$activeLease = -1;

	@Override
	public GpuBufferSlice.MappedView vanadium$tryWrite(long offset, long length) {
		if (!this.canPersistentMap || this.mappingRefCount != 1 || this.mappedBuffer == null
				|| (this.usage() & GpuBuffer.USAGE_MAP_WRITE) == 0 || this.isClosed()
				|| offset < 0 || length <= 0 || offset > Integer.MAX_VALUE || length > Integer.MAX_VALUE
				|| offset + length > this.size() || !VanadiumCommon.config().backendGlDispatchCache) return null;
		int slot = vanadium$acquireViewSlot(offset, length);
		if (slot < 0) return null;
		try {
			if (vanadium$leases == null) {
				vanadium$leases = new GpuBufferSlice.MappedView[vanadium$cachedViews.length];
			} else if (slot >= vanadium$leases.length) {
				vanadium$leases = Arrays.copyOf(vanadium$leases, vanadium$cachedViews.length);
			}
			var lease = vanadium$leases[slot];
			if (lease == null || lease.data() != vanadium$cachedViews[slot]) {
				lease = new GpuBufferSlice.MappedView(vanadium$cachedSlices[slot], vanadium$cachedViews[slot],
					this::vanadium$releaseWrite);
				vanadium$leases[slot] = lease;
			}
			vanadium$activeLease = slot;
			this.mappingRefCount++;
			return lease;
		} catch (Throwable failure) {
			vanadium$busyViews[slot] = false;
			throw failure;
		}
	}

	@Unique
	private void vanadium$releaseWrite() {
		int slot = vanadium$activeLease;
		if (slot < 0) return;
		vanadium$activeLease = -1;
		vanadium$finishView(slot);
	}

	@Unique private GpuBufferSlice[] vanadium$cachedSlices;
	@Unique private ByteBuffer[] vanadium$cachedViews;
	@Unique private boolean[] vanadium$busyViews;
	@Unique private ByteBuffer vanadium$cachedMapping;
	@Unique private ByteOrder vanadium$cachedOrder;
	@Unique private boolean vanadium$viewCacheDisabled;

	protected GlDirectBufferFlushMixin(int usage, long size, int handle, boolean canPersistentMap) {
		super(usage, size, handle, canPersistentMap);
	}

	/**
	 * @author Vanadium
	 * @reason Reuses the cached slice and {@code ByteBuffer} view for block-aligned render-thread
	 *         maps of persistently mapped buffers, eliminating the per-map
	 *         {@code GpuBufferSlice} + {@code DirectByteBuffer} allocations. All seven vanilla
	 *         preconditions run first in vanilla's order with vanilla's messages, and the
	 *         {@code mappingRefCount} increment still precedes the initial
	 *         {@code glMapBufferRange} exactly as in vanilla.
	 */
	@Overwrite
	public GpuBufferSlice.MappedView map(long offset, long length, boolean read, boolean write) {
		if (this.isClosed()) {
			throw new IllegalStateException("Buffer already closed");
		}
		if (!read && !write) {
			throw new IllegalArgumentException("At least read or write must be true");
		}
		if (read && (this.usage() & GpuBuffer.USAGE_MAP_READ) == 0) {
			throw new IllegalStateException("Buffer is not readable");
		}
		if (write && (this.usage() & GpuBuffer.USAGE_MAP_WRITE) == 0) {
			throw new IllegalStateException("Buffer is not writable");
		}
		if (offset + length > this.size()) {
			throw new IllegalArgumentException("Cannot map more data than this buffer can hold (attempting to map "
				+ length + " bytes at offset " + offset + " from " + this.size() + " size buffer)");
		}
		if (offset > Integer.MAX_VALUE || length > Integer.MAX_VALUE) {
			throw new IllegalArgumentException("Mapping buffers larger than 2GB is not supported");
		}
		if (offset < 0L || length < 0L) {
			throw new IllegalArgumentException("Offset or length must be positive integer values");
		}
		int refBefore = this.mappingRefCount;
		this.mappingRefCount = refBefore + 1;
		if (this.mappedBuffer == null) {
			GlStateManager.clearGlErrors();
			this.mappedBuffer = this.dsa.mapBufferRange(this.handle(), 0L, this.size(), this.mappingFlags, this.usage());
			if (this.mappedBuffer == null) {
				throw new IllegalStateException("Failed to map buffer");
			}
		}
		// Persistently mapped GlBuffer.Direct maps (0, size) once in <init>, so its refcount is
		// always >= 1; a single active caller sits at refBefore == 1 (non-persistent == 0).
		boolean persistent = this.canPersistentMap
			&& (this.usage() & (GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_MAP_WRITE)) != 0;
		// Slot acquisition runs after the initial map can no longer fail, so a failed map never
		// leaks a busy view slot; refBefore keeps the pre-increment vanilla observation.
		int slot = VanadiumCommon.config().backendGlDispatchCache && persistent && refBefore > 0
			? this.vanadium$acquireViewSlot(offset, length) : -1;
		GpuBufferSlice slice;
		ByteBuffer data;
		if (slot >= 0) {
			slice = this.vanadium$cachedSlices[slot];
			data = this.vanadium$cachedViews[slot];
		} else {
			slice = this.slice(offset, length);
			data = MemoryUtil.memSlice(this.mappedBuffer, (int) offset, (int) length);
		}
		return new GpuBufferSlice.MappedView(slice, data, new RangeUnmap(this, slot));
	}

	/**
	 * Claims the cached view slot for {@code [offset, offset + length)}, populating it on first
	 * use, or returns -1 when the range is not cacheable or its slot is still owned by an open
	 * view.
	 *
	 * <p>Runs on every uniform map, so it checks the render thread with a cached {@code Thread}
	 * identity first (same latch pattern as the 26.2 mixin) and takes the block-aligned index
	 * from {@link MappedViewSlotIndex}.
	 */
	@Unique
	int vanadium$acquireViewSlot(long offset, long length) {
		if (this.vanadium$viewCacheDisabled) {
			return -1;
		}
		int slot = MappedViewSlotIndex.index(offset, length);
		if (slot < 0) {
			return -1;
		}
		Thread cur = Thread.currentThread();
		if (cur != vanadium$renderThread) {
			if (vanadium$renderThread != null || !RenderSystem.isOnRenderThread()) {
				return -1;
			}
			vanadium$renderThread = cur;
		}
		ByteBuffer mapping = this.mappedBuffer;
		if (this.vanadium$cachedMapping != mapping) {
			if (this.vanadium$cachedMapping != null) {
				// A persistent mapping never moves; if it somehow did, stop caching rather than
				// risk handing out views of stale memory.
				this.vanadium$viewCacheDisabled = true;
				this.vanadium$cachedSlices = null;
				this.vanadium$cachedViews = null;
				this.vanadium$busyViews = null;
				this.vanadium$cachedMapping = null;
				return -1;
			}
			this.vanadium$cachedMapping = mapping;
		}
		vanadium$ensureViewCapacity(slot + 1);
		if (this.vanadium$busyViews[slot]) {
			return -1;
		}
		GpuBufferSlice slice = this.vanadium$cachedSlices[slot];
		if (slice == null || slice.length() != length) {
			this.vanadium$cachedSlices[slot] = this.slice(offset, length);
		}
		ByteBuffer view = this.vanadium$cachedViews[slot];
		if (view == null || view.capacity() != (int) length) {
			view = MemoryUtil.memSlice(mapping, (int) offset, (int) length);
			if (this.vanadium$cachedOrder == null) {
				this.vanadium$cachedOrder = view.order();
			}
			this.vanadium$cachedViews[slot] = view;
		}
		view.clear();
		view.order(this.vanadium$cachedOrder);
		this.vanadium$busyViews[slot] = true;
		return slot;
	}

	@Unique
	private void vanadium$ensureViewCapacity(int required) {
		boolean[] busy = this.vanadium$busyViews;
		if (busy != null && busy.length >= required) {
			return;
		}
		int capacity = busy == null ? 16 : busy.length;
		while (capacity < required) {
			capacity <<= 1;
		}
		capacity = Math.min(capacity, VANADIUM$MAX_CACHED_VIEWS);
		if (busy == null) {
			this.vanadium$cachedSlices = new GpuBufferSlice[capacity];
			this.vanadium$cachedViews = new ByteBuffer[capacity];
			this.vanadium$busyViews = new boolean[capacity];
		} else {
			this.vanadium$cachedSlices = Arrays.copyOf(this.vanadium$cachedSlices, capacity);
			this.vanadium$cachedViews = Arrays.copyOf(this.vanadium$cachedViews, capacity);
			this.vanadium$busyViews = Arrays.copyOf(busy, capacity);
		}
	}

	@Unique
	void vanadium$finishView(int slot) {
		boolean[] busy = this.vanadium$busyViews;
		if (slot >= 0 && busy != null && slot < busy.length) {
			busy[slot] = false;
		}
		this.unmap();
	}

	/**
	 * One-shot per-view close callback (vanilla's {@code Direct$1} cannot be instantiated from
	 * another package). It only releases the view slot and runs vanilla's unmap; 26.3 has no
	 * explicit flush step.
	 */
	private static final class RangeUnmap implements Runnable {
		private final GlDirectBufferFlushMixin owner;
		private final int slot;
		private boolean closed;

		RangeUnmap(GlDirectBufferFlushMixin owner, int slot) {
			this.owner = owner;
			this.slot = slot;
		}

		@Override
		public void run() {
			if (closed) {
				return;
			}
			closed = true;
			owner.vanadium$finishView(slot);
		}
	}
}
