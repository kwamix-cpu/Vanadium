package com.gauntlet.mixin.client.backend;

import com.gauntlet.GauntletCommon;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.buffers.GpuBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Retains warm fence-complete GPU buffers in {@code StagedVertexBuffer$GpuBufferPool.available}
 * across frames instead of destroying every idle buffer at {@code endFrame()}. Uses 10-second
 * wall-clock idle eviction amortized to at most one idle close per frame (while enforcing hard
 * count and byte caps immediately) to avoid periodic GPU buffer destruction spikes.
 *
 * <p>Timestamps are stored in a flat 4-entry parallel array matching {@code GAUNTLET$MAX_IDLE_BUFFERS}
 * instead of a hash map, eliminating per-take {@code System.identityHashCode} and {@code shiftKeys}
 * overhead on every frame.
 */
@Mixin(targets = "net.minecraft.client.renderer.StagedVertexBuffer$GpuBufferPool")
abstract class StagedVertexBufferPoolMixin {
	@Unique private static final int GAUNTLET$MAX_IDLE_BUFFERS = 4;
	@Unique private static final long GAUNTLET$MAX_IDLE_BYTES = 16L * 1024L * 1024L;
	@Unique private static final long GAUNTLET$IDLE_EVICT_NS = 10_000_000_000L;
	@Unique private static final int GAUNTLET$MAX_RECYCLE_LISTS = 4;
	@Unique private static final int GAUNTLET$MAX_RETAINED_LIST_SIZE = 16;

	@Shadow @Final private List<GpuBuffer> available;
	@Shadow @Final private List<StagedVertexBuffer.GpuBufferPool.PendingRecycle> pendingRecycle;

	@Unique private GpuBuffer[] gauntlet$idleBufs;
	@Unique private long[] gauntlet$idleSince;
	@Unique private int gauntlet$idleCount;
	@Unique @SuppressWarnings("unchecked")
	private final ArrayList<GpuBuffer>[] gauntlet$recycleListPool = new ArrayList[GAUNTLET$MAX_RECYCLE_LISTS];
	@Unique private int gauntlet$recycleListPoolSize;

	@Unique
	private long gauntlet$getIdleSince(GpuBuffer buf) {
		int count = this.gauntlet$idleCount;
		GpuBuffer[] bufs = this.gauntlet$idleBufs;
		for (int i = 0; i < count; i++) {
			if (bufs[i] == buf) {
				return this.gauntlet$idleSince[i];
			}
		}
		return Long.MIN_VALUE;
	}

	@Unique
	private void gauntlet$putIdleSince(GpuBuffer buf, long since) {
		GpuBuffer[] bufs = this.gauntlet$idleBufs;
		long[] times = this.gauntlet$idleSince;
		int count = this.gauntlet$idleCount;
		if (bufs == null) {
			bufs = this.gauntlet$idleBufs = new GpuBuffer[GAUNTLET$MAX_IDLE_BUFFERS + 2];
			times = this.gauntlet$idleSince = new long[GAUNTLET$MAX_IDLE_BUFFERS + 2];
		} else if (count == bufs.length) {
			int next = bufs.length * 2;
			bufs = this.gauntlet$idleBufs = Arrays.copyOf(bufs, next);
			times = this.gauntlet$idleSince = Arrays.copyOf(times, next);
		}
		bufs[count] = buf;
		times[count] = since;
		this.gauntlet$idleCount = count + 1;
	}

	@Unique
	private void gauntlet$removeIdle(GpuBuffer buf) {
		int count = this.gauntlet$idleCount;
		if (count == 0) {
			return;
		}
		GpuBuffer[] bufs = this.gauntlet$idleBufs;
		for (int i = 0; i < count; i++) {
			if (bufs[i] == buf) {
				int last = count - 1;
				bufs[i] = bufs[last];
				this.gauntlet$idleSince[i] = this.gauntlet$idleSince[last];
				bufs[last] = null;
				this.gauntlet$idleCount = last;
				return;
			}
		}
	}

	@Unique
	private void gauntlet$clearIdle() {
		int count = this.gauntlet$idleCount;
		if (count > 0) {
			Arrays.fill(this.gauntlet$idleBufs, 0, count, null);
			this.gauntlet$idleCount = 0;
		}
	}

	@ModifyReturnValue(method = "takeBestAvailable", at = @At("RETURN"))
	private GpuBuffer gauntlet$clearAgeOnTake(GpuBuffer taken) {
		if (taken != null && this.gauntlet$idleCount > 0) {
			gauntlet$removeIdle(taken);
		}
		return taken;
	}

	@Redirect(
		method = "endFrame",
		at = @At(value = "INVOKE", target = "Ljava/util/List;copyOf(Ljava/util/Collection;)Ljava/util/List;")
	)
	@SuppressWarnings("unchecked")
	private List<GpuBuffer> gauntlet$copyUsedIntoPooledList(Collection<GpuBuffer> used) {
		if (!GauntletCommon.config().backendGlDispatchCache && !GauntletCommon.config().backendVulkanModernGpu) {
			return List.copyOf(used);
		}
		ArrayList<GpuBuffer> copy;
		int poolSize = this.gauntlet$recycleListPoolSize;
		if (poolSize > 0) {
			copy = this.gauntlet$recycleListPool[--poolSize];
			this.gauntlet$recycleListPool[poolSize] = null;
			this.gauntlet$recycleListPoolSize = poolSize;
		} else {
			copy = new ArrayList<>(Math.max(4, used.size()));
		}
		if (used instanceof List<?> list) {
			for (int i = 0, n = list.size(); i < n; i++) {
				copy.add((GpuBuffer) list.get(i));
			}
		} else {
			copy.addAll(used);
		}
		return copy;
	}

	/**
	 * @author Gauntlet
	 * @reason Indexed fence-recycle pass eliminating per-frame removeIf Predicate capture and returning pooled lists.
	 */
	@Overwrite
	private void tryRecycleBuffers() {
		List<StagedVertexBuffer.GpuBufferPool.PendingRecycle> pending = this.pendingRecycle;
		int n = pending.size();
		if (n == 0) {
			return;
		}
		List<GpuBuffer> avail = this.available;
		int write = 0;
		for (int i = 0; i < n; i++) {
			StagedVertexBuffer.GpuBufferPool.PendingRecycle entry = pending.get(i);
			List<GpuBuffer> recycled = entry.tryRecycle();
			if (recycled != null) {
				int m = recycled.size();
				for (int j = 0; j < m; j++) {
					avail.add(recycled.get(j));
				}
				if (recycled instanceof ArrayList<GpuBuffer> list && m <= GAUNTLET$MAX_RETAINED_LIST_SIZE
						&& this.gauntlet$recycleListPoolSize < GAUNTLET$MAX_RECYCLE_LISTS) {
					list.clear();
					this.gauntlet$recycleListPool[this.gauntlet$recycleListPoolSize++] = list;
				}
			} else {
				if (write != i) {
					pending.set(write, entry);
				}
				write++;
			}
		}
		for (int i = n - 1; i >= write; i--) {
			pending.remove(i);
		}
	}

	@Redirect(
		method = "endFrame",
		at = @At(value = "INVOKE", target = "Ljava/util/List;isEmpty()Z", ordinal = 1)
	)
	private boolean gauntlet$retainWarmIdleBuffers(List<GpuBuffer> avail) {
		if (!GauntletCommon.config().backendGlDispatchCache && !GauntletCommon.config().backendVulkanModernGpu) {
			gauntlet$clearIdle();
			return avail.isEmpty();
		}
		if (avail.isEmpty()) {
			gauntlet$clearIdle();
			return true;
		}
		long now = System.nanoTime();
		if (now == Long.MIN_VALUE) {
			now = Long.MIN_VALUE + 1L;
		}
		// 1. Stamp newly recycled buffers, sum live bytes, and identify the single oldest expired buffer.
		long totalBytes = 0L;
		int bestExpiredIdx = -1;
		long bestExpiredAge = -1L;
		for (int i = avail.size() - 1; i >= 0; i--) {
			GpuBuffer buf = avail.get(i);
			long since = gauntlet$getIdleSince(buf);
			long size = buf.size();
			if (since == Long.MIN_VALUE) {
				gauntlet$putIdleSince(buf, now);
			} else {
				long age = now - since;
				if (age >= GAUNTLET$IDLE_EVICT_NS && age > bestExpiredAge) {
					bestExpiredAge = age;
					bestExpiredIdx = i;
				}
			}
			totalBytes += size;
		}
		// 2. Amortized idle eviction: close at most 1 age-expired buffer per frame.
		if (bestExpiredIdx >= 0) {
			GpuBuffer expired = avail.remove(bestExpiredIdx);
			gauntlet$removeIdle(expired);
			totalBytes -= expired.size();
			expired.close();
		}
		// 3. Enforce hard count and byte caps immediately, evicting oldest (largest on tie) first.
		while (avail.size() > GAUNTLET$MAX_IDLE_BUFFERS || (totalBytes > GAUNTLET$MAX_IDLE_BYTES && !avail.isEmpty())) {
			int victim = 0;
			GpuBuffer vBuf = avail.get(0);
			long vAge = now - gauntlet$getIdleSince(vBuf);
			long vSize = vBuf.size();
			for (int i = 1, n = avail.size(); i < n; i++) {
				GpuBuffer c = avail.get(i);
				long cAge = now - gauntlet$getIdleSince(c);
				long cSize = c.size();
				if (cAge > vAge || (cAge == vAge && cSize > vSize)) {
					victim = i;
					vBuf = c;
					vAge = cAge;
					vSize = cSize;
				}
			}
			avail.remove(victim);
			gauntlet$removeIdle(vBuf);
			totalBytes -= vSize;
			vBuf.close();
		}
		// Tell vanilla the remaining available list needs no unconditional close+clear.
		return true;
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void gauntlet$clearIdleMapOnClose(CallbackInfo ci) {
		gauntlet$clearIdle();
		for (int i = 0; i < this.gauntlet$recycleListPoolSize; i++) {
			this.gauntlet$recycleListPool[i] = null;
		}
		this.gauntlet$recycleListPoolSize = 0;
	}
}
