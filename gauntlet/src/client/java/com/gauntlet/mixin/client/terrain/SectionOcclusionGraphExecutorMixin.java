package com.gauntlet.mixin.client.terrain;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.terrain.ReusableLongSetCopy;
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
	private static final ExecutorService GAUNTLET$OCCLUSION_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Gauntlet-Occlusion");
		t.setDaemon(true);
		t.setPriority(Thread.NORM_PRIORITY);
		return t;
	});

	@Unique private final LongOpenHashSet[] gauntlet$scratchEmpty = new LongOpenHashSet[] {
		new LongOpenHashSet(256), new LongOpenHashSet(256)
	};
	@Unique private final LongOpenHashSet[] gauntlet$scratchLoaded = new LongOpenHashSet[] {
		new LongOpenHashSet(256), new LongOpenHashSet(256)
	};
	@Unique private volatile boolean gauntlet$slot0InFlight;
	@Unique private volatile boolean gauntlet$slot1InFlight;
	@Unique private int gauntlet$activeSlot = -1;

	@Unique
	private int gauntlet$acquireFreeSlot() {
		if (!this.gauntlet$slot0InFlight) {
			return 0;
		}
		if (!this.gauntlet$slot1InFlight) {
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
	private LongOpenHashSet gauntlet$reuseEmptySnapshot(LongOpenHashSet source, Operation<LongOpenHashSet> original) {
		this.gauntlet$activeSlot = -1;
		if (!GauntletCommon.config().terrainAsyncGraphUpdates || !ReusableLongSetCopy.isAvailable()) {
			return original.call(source);
		}
		int slot = gauntlet$acquireFreeSlot();
		if (slot < 0) {
			return original.call(source);
		}
		LongOpenHashSet dst = this.gauntlet$scratchEmpty[slot];
		if (!ReusableLongSetCopy.copyInto(source, dst)) {
			return original.call(source);
		}
		this.gauntlet$activeSlot = slot;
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
	private LongOpenHashSet gauntlet$reuseLoadedSnapshot(LongOpenHashSet source, Operation<LongOpenHashSet> original) {
		int slot = this.gauntlet$activeSlot;
		if (slot < 0 || !GauntletCommon.config().terrainAsyncGraphUpdates) {
			return original.call(source);
		}
		LongOpenHashSet dst = this.gauntlet$scratchLoaded[slot];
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
	private CompletableFuture<Void> gauntlet$runOnDedicatedOcclusionThread(Runnable task, Executor fallback, Operation<CompletableFuture<Void>> original) {
		int slot = this.gauntlet$activeSlot;
		this.gauntlet$activeSlot = -1;
		Executor target = GauntletCommon.config().terrainAsyncGraphUpdates ? GAUNTLET$OCCLUSION_EXECUTOR : fallback;
		if (slot < 0) {
			return original.call(task, target);
		}
		if (slot == 0) {
			this.gauntlet$slot0InFlight = true;
		} else {
			this.gauntlet$slot1InFlight = true;
		}
		Runnable guarded = () -> {
			try {
				task.run();
			} finally {
				if (slot == 0) {
					this.gauntlet$slot0InFlight = false;
				} else {
					this.gauntlet$slot1InFlight = false;
				}
			}
		};
		return original.call(guarded, target);
	}
}
