package com.gauntlet.mixin.client.backend;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.backend.TransientEvictionPacer;
import com.gauntlet.render.backend.TransientRetireSupport;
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
@Mixin(TransientBlockAllocator.class)
abstract class TransientBlockAllocatorMixin<T> {
	@Unique private static final long GAUNTLET$IDLE_EVICT_NS = 10_000_000_000L;

	@Shadow @Final private long blockSize;
	@Shadow @Final private TransientBlockAllocator.Allocator<T> allocator;
	@Shadow @Final private ReferenceArrayList<T> freeBlocks;
	@Shadow @Final private ReferenceArrayList<T> usedBlocks;
	@Shadow @Final private ReferenceArrayList<T> specialBlocks;
	@Shadow private T currentBlock;
	@Shadow private long currentOffset;

	@Unique private boolean gauntlet$closed;
	@Unique private boolean gauntlet$hasIdleSince;
	@Unique private long gauntlet$idleSinceNs;
	@Unique private TransientRetireSupport.RetireTask<T>[] gauntlet$retirePool;
	@Unique private int[] gauntlet$retirePoolCount;
	@Unique private TransientRetireSupport.RetireHandler<T> gauntlet$retireHandler;

	@Inject(method = "close", at = @At("HEAD"))
	private void gauntlet$markClosed(CallbackInfo ci) {
		gauntlet$closed = true;
		gauntlet$hasIdleSince = false;
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void gauntlet$drainRetainedOnClose(CallbackInfo ci) {
		gauntlet$freeAll();
	}

	/**
	 * @author Gauntlet
	 * @reason Preserves warm-block retention + 10 s idle eviction while replacing per-frame
	 *         {@code ReferenceArrayList.clone()} (x2) and closure allocations with a bounded
	 *         per-allocator retirement task pool.
	 */
	@Overwrite
	@SuppressWarnings("unchecked")
	public Runnable rotate() {
		this.currentBlock = null;
		this.currentOffset = this.blockSize;
		boolean retainEnabled = !gauntlet$closed
			&& (GauntletCommon.config().backendVulkanModernGpu
				|| GauntletCommon.config().terrainVulkanMeshShaders
				|| GauntletCommon.config().backendGlDispatchCache);
		if (!retainEnabled) {
			gauntlet$hasIdleSince = false;
			for (int i = 0, n = this.freeBlocks.size(); i < n; i++) {
				this.allocator.free(this.freeBlocks.get(i));
			}
			this.freeBlocks.clear();
		} else if (!TransientRetireSupport.hasIdleBlocks(freeBlocks.size(), !usedBlocks.isEmpty())) {
			gauntlet$hasIdleSince = false;
		} else {
			long now = System.nanoTime();
			if (!gauntlet$hasIdleSince) {
				gauntlet$hasIdleSince = true;
				gauntlet$idleSinceNs = now;
			} else if (now - gauntlet$idleSinceNs >= GAUNTLET$IDLE_EVICT_NS
					&& TransientEvictionPacer.tryClaimFrameEviction()) {
				allocator.free(freeBlocks.pop());
				if (freeBlocks.isEmpty()) gauntlet$hasIdleSince = false;
			}
		}

		if (this.usedBlocks.isEmpty() && this.specialBlocks.isEmpty()) {
			return TransientRetireSupport.NOOP;
		}
		if (this.gauntlet$retirePool == null) {
			this.gauntlet$retirePool = new TransientRetireSupport.RetireTask[TransientRetireSupport.MAX_POOLED_TASKS];
			this.gauntlet$retirePoolCount = new int[1];
			this.gauntlet$retireHandler = this::gauntlet$retireBlocks;
		}
		TransientRetireSupport.RetireTask<T> task;
		synchronized (this.gauntlet$retirePool) {
			int c = this.gauntlet$retirePoolCount[0];
			if (c > 0) {
				this.gauntlet$retirePoolCount[0] = c - 1;
				task = this.gauntlet$retirePool[c - 1];
				this.gauntlet$retirePool[c - 1] = null;
			} else {
				task = new TransientRetireSupport.RetireTask<>(
					this.gauntlet$retireHandler, this.gauntlet$retirePool, this.gauntlet$retirePoolCount);
			}
		}
		task.armFrom(this.usedBlocks, this.specialBlocks);
		return task;
	}

	@Unique
	private void gauntlet$retireBlocks(ReferenceArrayList<T> used, ReferenceArrayList<T> special) {
		boolean retainEnabled = !gauntlet$closed
			&& (GauntletCommon.config().backendVulkanModernGpu
				|| GauntletCommon.config().terrainVulkanMeshShaders
				|| GauntletCommon.config().backendGlDispatchCache);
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
		if (gauntlet$closed) {
			gauntlet$freeAll();
		} else if (retainEnabled) {
			gauntlet$trimToWarmCap();
		}
	}

	@Unique
	private void gauntlet$trimToWarmCap() {
		if (freeBlocks.size() <= 2) return;
		int limit = TransientRetireSupport.warmBlockLimit(blockSize);
		while (freeBlocks.size() > limit) {
			allocator.free(freeBlocks.pop());
		}
	}

	@Unique
	private void gauntlet$freeAll() {
		while (!freeBlocks.isEmpty()) {
			allocator.free(freeBlocks.pop());
		}
	}
}
