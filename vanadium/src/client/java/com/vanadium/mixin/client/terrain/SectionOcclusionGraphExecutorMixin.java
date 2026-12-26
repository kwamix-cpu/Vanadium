package com.vanadium.mixin.client.terrain;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.terrain.ReusableLongSetCopy;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Isolates {@link SectionOcclusionGraph}'s async full-graph rebuild onto a dedicated single-thread
 * daemon executor at {@link Thread#NORM_PRIORITY} and true 2-slot double-buffers the
 * {@code emptySections} and {@code loadedChunks} {@link LongOpenHashSet} snapshots via zero-rehash
 * {@link ReusableLongSetCopy} (~88 MB of large {@code long[]} clones eliminated at ~5 us/copy).
 */
@Mixin(SectionOcclusionGraph.class)
abstract class SectionOcclusionGraphExecutorMixin {
	@Unique
	private static final ExecutorService VANADIUM$OCCLUSION_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Vanadium-Occlusion");
		t.setDaemon(true);
		t.setPriority(Thread.NORM_PRIORITY);
		return t;
	});

	@Unique private final LongOpenHashSet[] vanadium$scratchEmpty = new LongOpenHashSet[] {
		new LongOpenHashSet(256), new LongOpenHashSet(256)
	};
	@Unique private final LongOpenHashSet[] vanadium$scratchLoaded = new LongOpenHashSet[] {
		new LongOpenHashSet(256), new LongOpenHashSet(256)
	};
	@Unique private volatile boolean vanadium$slot0InFlight;
	@Unique private volatile boolean vanadium$slot1InFlight;
	@Unique private int vanadium$activeSlot = -1;

	@Unique
	private int vanadium$acquireFreeSlot() {
		if (!this.vanadium$slot0InFlight) {
			return 0;
		}
		if (!this.vanadium$slot1InFlight) {
			return 1;
		}
		return -1;
	}

	@WrapOperation(
		method = "scheduleFullUpdate",
		at = @At(
			value = "INVOKE",
			target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;clone()Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;",
			ordinal = 0
		)
	)
	private LongOpenHashSet vanadium$reuseEmptySnapshot(LongOpenHashSet source, Operation<LongOpenHashSet> original) {
		this.vanadium$activeSlot = -1;
		if (!VanadiumCommon.config().terrainAsyncGraphUpdates || !ReusableLongSetCopy.isAvailable()) {
			return original.call(source);
		}
		int slot = vanadium$acquireFreeSlot();
		if (slot < 0) {
			return original.call(source);
		}
		LongOpenHashSet dst = this.vanadium$scratchEmpty[slot];
		if (!ReusableLongSetCopy.copyInto(source, dst)) {
			return original.call(source);
		}
		this.vanadium$activeSlot = slot;
		return dst;
	}

	@WrapOperation(
		method = "scheduleFullUpdate",
		at = @At(
			value = "INVOKE",
			target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;clone()Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;",
			ordinal = 1
		)
	)
	private LongOpenHashSet vanadium$reuseLoadedSnapshot(LongOpenHashSet source, Operation<LongOpenHashSet> original) {
		int slot = this.vanadium$activeSlot;
		if (slot < 0 || !VanadiumCommon.config().terrainAsyncGraphUpdates) {
			return original.call(source);
		}
		LongOpenHashSet dst = this.vanadium$scratchLoaded[slot];
		if (!ReusableLongSetCopy.copyInto(source, dst)) {
			return original.call(source);
		}
		return dst;
	}

	@WrapOperation(
		method = "scheduleFullUpdate",
		at = @At(
			value = "INVOKE",
			target = "Ljava/util/concurrent/CompletableFuture;runAsync(Ljava/lang/Runnable;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"
		)
	)
	private CompletableFuture<Void> vanadium$runOnDedicatedOcclusionThread(Runnable task, Executor fallback, Operation<CompletableFuture<Void>> original) {
		int slot = this.vanadium$activeSlot;
		this.vanadium$activeSlot = -1;
		Executor target = VanadiumCommon.config().terrainAsyncGraphUpdates ? VANADIUM$OCCLUSION_EXECUTOR : fallback;
		if (slot < 0) {
			return original.call(task, target);
		}
		if (slot == 0) {
			this.vanadium$slot0InFlight = true;
		} else {
			this.vanadium$slot1InFlight = true;
		}
		Runnable guarded = () -> {
			try {
				task.run();
			} finally {
				if (slot == 0) {
					this.vanadium$slot0InFlight = false;
				} else {
					this.vanadium$slot1InFlight = false;
				}
			}
		};
		return original.call(guarded, target);
	}
}
