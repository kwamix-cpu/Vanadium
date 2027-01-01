package com.vanadium.mixin.client.backend;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.backend.TransientEvictionPacer;
import com.vanadium.render.backend.TransientRetireSupport;
import com.mojang.blaze3d.util.TransientBlockAllocator;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Retains a bounded reserve in {@link TransientBlockAllocator#freeBlocks} across frame submits
 * instead of freeing all free blocks on every {@code rotate()} and unconditionally popping/freeing
 * one regular used block on retirement (eliminating steady-state {@code vmaCreateBuffer} /
 * {@code vmaDestroyBuffer} churn), AND pools retirement tasks + lists so {@code rotate()} allocates
 * zero {@code ReferenceArrayList.clone()} arrays or lambdas per frame (~2.1 MB / 6 s saved).
 */
@Mixin(value = TransientBlockAllocator.class, priority = 500)
abstract class TransientBlockAllocatorMixin<T> {
	@Unique private static final long VANADIUM$IDLE_EVICT_NS = 10_000_000_000L;

	@Shadow @Final private long blockSize;
	@Shadow @Final private TransientBlockAllocator.Allocator<T> allocator;
	@Shadow @Final private ReferenceArrayList<T> freeBlocks;
	@Shadow @Final private ReferenceArrayList<T> usedBlocks;
	@Shadow @Final private ReferenceArrayList<T> specialBlocks;
	@Shadow private T currentBlock;
	@Shadow private long currentOffset;

	@Unique private boolean vanadium$closed;
	@Unique private boolean vanadium$hasIdleSince;
	@Unique private long vanadium$idleSinceNs;
	@Unique private TransientRetireSupport.RetireTask<T>[] vanadium$retirePool;
	@Unique private int[] vanadium$retirePoolCount;
	@Unique private TransientRetireSupport.RetireHandler<T> vanadium$retireHandler;

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$markClosed(CallbackInfo ci) {
		vanadium$closed = true;
		vanadium$hasIdleSince = false;
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void vanadium$drainRetainedOnClose(CallbackInfo ci) {
		vanadium$freeAll();
	}

	/**
	 * @author Vanadium
	 * @reason Preserves warm-block retention + 10 s idle eviction while replacing per-frame
	 *         {@code ReferenceArrayList.clone()} (x2) and closure allocations with a bounded
	 *         per-allocator retirement task pool.
	 */
	@Overwrite
	@SuppressWarnings("unchecked")
	public Runnable rotate() {
		this.currentBlock = null;
		this.currentOffset = this.blockSize;
		boolean retainEnabled = !vanadium$closed
			&& (VanadiumCommon.config().backendVulkanModernGpu
				|| VanadiumCommon.config().terrainVulkanMeshShaders
				|| VanadiumCommon.config().backendGlDispatchCache);
		if (!retainEnabled) {
			vanadium$hasIdleSince = false;
			for (int i = 0, n = this.freeBlocks.size(); i < n; i++) {
				this.allocator.free(this.freeBlocks.get(i));
			}
			this.freeBlocks.clear();
		} else if (!TransientRetireSupport.hasIdleBlocks(freeBlocks.size(), !usedBlocks.isEmpty())) {
			vanadium$hasIdleSince = false;
		} else {
			long now = System.nanoTime();
			if (!vanadium$hasIdleSince) {
				vanadium$hasIdleSince = true;
				vanadium$idleSinceNs = now;
			} else if (now - vanadium$idleSinceNs >= VANADIUM$IDLE_EVICT_NS
					&& TransientEvictionPacer.tryClaimFrameEviction()) {
				allocator.free(freeBlocks.pop());
				if (freeBlocks.isEmpty()) vanadium$hasIdleSince = false;
			}
		}

		if (this.usedBlocks.isEmpty() && this.specialBlocks.isEmpty()) {
			return TransientRetireSupport.NOOP;
		}
		if (this.vanadium$retirePool == null) {
			this.vanadium$retirePool = new TransientRetireSupport.RetireTask[TransientRetireSupport.MAX_POOLED_TASKS];
			this.vanadium$retirePoolCount = new int[1];
			this.vanadium$retireHandler = this::vanadium$retireBlocks;
		}
		TransientRetireSupport.RetireTask<T> task;
		synchronized (this.vanadium$retirePool) {
			int c = this.vanadium$retirePoolCount[0];
			if (c > 0) {
				this.vanadium$retirePoolCount[0] = c - 1;
				task = this.vanadium$retirePool[c - 1];
				this.vanadium$retirePool[c - 1] = null;
			} else {
				task = new TransientRetireSupport.RetireTask<>(
					this.vanadium$retireHandler, this.vanadium$retirePool, this.vanadium$retirePoolCount);
			}
		}
		task.armFrom(this.usedBlocks, this.specialBlocks);
		return task;
	}

	@Unique
	private void vanadium$retireBlocks(ReferenceArrayList<T> used, ReferenceArrayList<T> special) {
		boolean retainEnabled = !vanadium$closed
			&& (VanadiumCommon.config().backendVulkanModernGpu
				|| VanadiumCommon.config().terrainVulkanMeshShaders
				|| VanadiumCommon.config().backendGlDispatchCache);
		if (!used.isEmpty()) {
			if (!retainEnabled) {
				this.allocator.free(used.pop());
			}
			for (int i = 0, n = used.size(); i < n; i++) {
				this.freeBlocks.add(used.get(i));
			}
		}
		for (int i = 0, n = special.size(); i < n; i++) {
			this.allocator.free(special.get(i));
		}
		if (vanadium$closed) {
			vanadium$freeAll();
		} else if (retainEnabled) {
			vanadium$trimToWarmCap();
		}
	}

	@Unique
	private void vanadium$trimToWarmCap() {
		if (freeBlocks.size() <= 2) return;
		int limit = TransientRetireSupport.warmBlockLimit(blockSize);
		while (freeBlocks.size() > limit) {
			allocator.free(freeBlocks.pop());
		}
	}

	@Unique
	private void vanadium$freeAll() {
		while (!freeBlocks.isEmpty()) {
			allocator.free(freeBlocks.pop());
		}
	}
}
