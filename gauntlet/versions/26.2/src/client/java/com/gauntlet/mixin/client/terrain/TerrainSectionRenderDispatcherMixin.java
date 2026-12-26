package com.gauntlet.mixin.client.terrain;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.terrain.DirectMeshletPolicy;
import com.gauntlet.render.terrain.DirectMeshletUploads;
import com.gauntlet.render.terrain.SlabStagingBuffer;
import com.gauntlet.render.terrain.TerrainUploadQueue;
import com.gauntlet.core.pacing.FrameBudgetPacer;
import com.gauntlet.core.terrain.StagingUploadBudget;
import com.gauntlet.mixin.client.backend.StagingBufferUsageAccessor;
import com.gauntlet.render.pacing.GauntletPacerRuntime;
import com.gauntlet.render.pacing.StagingFlushState;
import com.gauntlet.render.terrain.ChunkRenderBatcher;
import com.gauntlet.render.terrain.SectionDispatcherEpoch;
import com.gauntlet.render.terrain.SectionMeshRenderCache;
import com.gauntlet.render.terrain.UberGpuBufferBudgetControl;
import com.gauntlet.render.terrain.UberGpuBufferHysteresis;
import com.gauntlet.render.terrain.UberGpuBufferSlot;
import java.nio.ByteBuffer;
import java.util.Arrays;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.StagingBuffer;
import com.mojang.blaze3d.vertex.UberGpuBuffer;
import net.minecraft.TracingExecutor;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.concurrent.ExecutorService;
import com.gauntlet.core.terrain.ChunkBuildExecutor;
import net.minecraft.client.renderer.SectionBufferBuilderPool;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Tags the dispatcher's uber buffers with their (layer, vertex|index) slot and epoch, and paces
 * indexed GPU terrain uploads inside {@code uploadTerrainBuffersToGpu()} against the shared frame
 * streaming budget so rebuild/flight bursts never dump hundreds of meshes in one frame on either
 * OpenGL or Vulkan.
 */
@Mixin(SectionRenderDispatcher.class)
public abstract class TerrainSectionRenderDispatcherMixin implements SectionDispatcherEpoch {
	@Shadow @Final private Map<ChunkSectionLayer, Object> chunkUberBuffers;
	@Shadow @Final private StagingBuffer stagingBuffer;
	@Shadow @Final @Mutable private TracingExecutor executor;
	@Shadow @Final private ReentrantLock copyLock;

	@Unique private int gauntlet$epoch;
	@Unique private TerrainUploadQueue gauntlet$uploads;
	@Unique private ExecutorService gauntlet$dedicatedChunkPool;

	@Unique private static final AtomicLong GAUNTLET$CHUNK_BUILD_THREAD = new AtomicLong();
	// Reusable rotated layer order for the paced upload (<= 4 layers; render-thread confined).
	@Unique private static final Object[] GAUNTLET$ROTATED_LAYERS = new Object[8];
	// Default fallback capacity if StagingBuffer.getWriteBuffer() is null; live watermarks are
	// computed as 35% / 50% / 65% of the actual active write-buffer capacity (which is 51.38 MiB
	// per ring slice on persistently-mapped OpenGL vs 102.76 MiB on CPU-staged Vulkan).
	@Unique private static final long GAUNTLET$DEFAULT_STAGING_CAPACITY = 102_760_448L;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void gauntlet$tagUberBuffers(TracingExecutor executor, RenderBuffers renderBuffers, SectionCompiler sectionCompiler,
										 Consumer<SectionRenderDispatcher.RenderSection> onSectionMeshUpdate, CallbackInfo ci) {
		gauntlet$swapInConfiguredChunkBuilderPool();
		int epoch = NEXT_EPOCH.getAndIncrement();
		for (Map.Entry<ChunkSectionLayer, Object> entry : chunkUberBuffers.entrySet()) {
			if (!(entry.getValue() instanceof TerrainSectionUberBuffersAccessor buffers)
				|| !(buffers.getGauntletVertexBuffer() instanceof UberGpuBufferSlot vertex)
				|| !(buffers.getGauntletIndexBuffer() instanceof UberGpuBufferSlot index)) {
				return; // leave epoch at 0: fast path disabled for this dispatcher
			}
			int layer = entry.getKey().ordinal();
			vertex.gauntlet$assignSlot(SectionMeshRenderCache.vertexSlot(layer), epoch);
			index.gauntlet$assignSlot(SectionMeshRenderCache.indexSlot(layer), epoch);
		}
		gauntlet$epoch = epoch;
	}

	@Shadow @Final private SectionBufferBuilderPool bufferPool;
	@Shadow public abstract boolean isQueueEmpty();

	@Unique
	private void gauntlet$swapInConfiguredChunkBuilderPool() {
		int configured = GauntletCommon.config().chunkBuilderThreads;
		try {
			int threads = ChunkBuildExecutor.threads(configured, bufferPool.getFreeBufferCount(),
				Runtime.getRuntime().availableProcessors());
			ChunkBuildExecutor pool = new ChunkBuildExecutor(threads, r -> {
				Thread t = new Thread(r, "Gauntlet-ChunkBuild-" + GAUNTLET$CHUNK_BUILD_THREAD.incrementAndGet());
				t.setDaemon(true);
				t.setPriority(Thread.NORM_PRIORITY - 1);
				return t;
			}, () -> !isQueueEmpty());
			this.gauntlet$dedicatedChunkPool = pool;
			this.executor = new TracingExecutor(pool);
		} catch (Throwable t) {
			// Fail-soft: keep vanilla's shared executor rather than breaking chunk building.
			this.gauntlet$dedicatedChunkPool = null;
			GauntletCommon.LOGGER.debug("Dedicated chunk builder pool unavailable: {}", t.toString());
		}
	}

	@Redirect(method = "<init>", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/vertex/StagingBuffer;create(Ljava/lang/String;Lcom/mojang/blaze3d/systems/GpuDevice;I)Lcom/mojang/blaze3d/vertex/StagingBuffer;"))
	private StagingBuffer gauntlet$slabStaging(String name, GpuDevice device, int size) {
		return SlabStagingBuffer.create(name, device, size);
	}

	@Inject(method = "uploadTerrainBuffersToGpu", at = @At("HEAD"), cancellable = true)
	private void gauntlet$pacedUploadTerrainBuffers(CallbackInfo ci) {
		if (this.stagingBuffer instanceof SlabStagingBuffer slabs) {
			slabs.frameTick(RenderSystem.getDevice().createCommandEncoder());
		}
		DirectMeshletPolicy.update();
		if (!GauntletCommon.config().framePacerAdaptiveUploadBudget) {
			DirectMeshletUploads.drain(null, DirectMeshletPolicy.epoch());
			return;
		}
		int totalStaged = 0;
		boolean anySkipped = false;
		for (Object raw : chunkUberBuffers.values()) {
			if (!(raw instanceof TerrainSectionUberBuffersAccessor buffers)
				|| !(buffers.getGauntletVertexBuffer() instanceof UberGpuBufferBudgetControl vCtrl)
				|| !(buffers.getGauntletIndexBuffer() instanceof UberGpuBufferBudgetControl iCtrl)) {
				return;
			}
			totalStaged += vCtrl.gauntlet$stagedCount() + iCtrl.gauntlet$stagedCount();
			if (!anySkipped && (vCtrl.gauntlet$hasSkippedStaged() || iCtrl.gauntlet$hasSkippedStaged())) {
				anySkipped = true;
			}
		}
		if (totalStaged == 0 && !DirectMeshletUploads.hasPending()) {
			if (gauntlet$uploads != null) gauntlet$uploads.clear();
			if (!anySkipped && !UberGpuBufferHysteresis.hasExpiredFreeHeaps(System.nanoTime())) {
				ci.cancel();
			}
			return;
		}

		// Defensive: every vanilla caller holds copyLock (reentrant, so free when held), and this
		// also protects staged-map deferral against unlocked third-party invocations.
		boolean heldLock = this.copyLock.isHeldByCurrentThread();
		if (!heldLock) {
			this.copyLock.lock();
		}
		try {
			this.gauntlet$pacedUploadBody(ci);
		} finally {
			if (!heldLock) {
				this.copyLock.unlock();
			}
		}
	}

	@Unique
	private static int gauntlet$headroomLadder(long remNs, long hiNs, long midNs, long lowNs, int hi, int mid, int low) {
		if (remNs >= hiNs) {
			return hi;
		}
		if (remNs >= midNs) {
			return mid;
		}
		if (remNs >= lowNs) {
			return low;
		}
		return 1;
	}

	@Unique
	private void gauntlet$pacedUploadBody(CallbackInfo ci) {
		GauntletPacerRuntime.beginFrameStreamingBudget();
		FrameBudgetPacer budget = GauntletPacerRuntime.budget();
		boolean capped = budget.effectiveTargetFps() > 0;
		long remNs = budget.remainingStreamingHeadroomNs(System.nanoTime());
		// Split capped vs uncapped headroom ladders: capped frames keep tight layer budgets to
		// protect the target present deadline, while uncapped frames admit larger batches (24/12/6)
		// so normal streaming bursts finish quickly and preserve ChunkRenderBatcher plan reuse
		// while still bounding giant multi-millisecond upload avalanches.
		int remainingBudget = capped
			? gauntlet$headroomLadder(remNs, 1_200_000L, 500_000L, 150_000L, 12, 6, 3)
			: gauntlet$headroomLadder(remNs, 1_200_000L, 500_000L, 150_000L, 24, 12, 6);
		if (budget.sharingOptionalWork() && GauntletPacerRuntime.frameHadGameTick()) {
			remainingBudget = Math.min(remainingBudget, remNs > 100_000L ? 2 : 1);
		}
		long stagingOffset;
		long stagingCap;
		if (this.stagingBuffer instanceof SlabStagingBuffer slabs) {
			stagingOffset = slabs.liveBytes();
			stagingCap = slabs.capacityBytes();
		} else {
			StagingBufferUsageAccessor stagingAcc = (StagingBufferUsageAccessor) (Object) this.stagingBuffer;
			stagingOffset = stagingAcc.gauntlet$nextWriteOffset();
			ByteBuffer writeBuf = stagingAcc.gauntlet$getWriteBuffer();
			stagingCap = (writeBuf != null && writeBuf.capacity() > 0)
				? (long) writeBuf.capacity()
				: GAUNTLET$DEFAULT_STAGING_CAPACITY;
		}
		remainingBudget = StagingUploadBudget.limit(remainingBudget, capped, (int) Math.min(Integer.MAX_VALUE, stagingOffset), stagingCap,
			StagingFlushState.isEmergencyFlush());
		boolean emergency = remainingBudget == Integer.MAX_VALUE;
		if (!emergency && stagingOffset >= stagingCap / 2) {
			budget.requestStagingDrain();
		}
		// Rank each mesh once across every vertex/index pair. Keep rotating the
		// starting layer in case a heap allocation or the deadline ends a pass early.
		int n = 0;
		int stagedUber = 0;
		boolean anySkipped = false;
		for (Object raw : chunkUberBuffers.values()) {
			GAUNTLET$ROTATED_LAYERS[n++] = raw;
			TerrainSectionUberBuffersAccessor buffers = (TerrainSectionUberBuffersAccessor) raw;
			UberGpuBufferBudgetControl vCtrl = (UberGpuBufferBudgetControl) buffers.getGauntletVertexBuffer();
			UberGpuBufferBudgetControl iCtrl = (UberGpuBufferBudgetControl) buffers.getGauntletIndexBuffer();
			stagedUber += vCtrl.gauntlet$stagedCount() + iCtrl.gauntlet$stagedCount();
			if (!anySkipped && (vCtrl.gauntlet$hasSkippedStaged() || iCtrl.gauntlet$hasSkippedStaged())) {
				anySkipped = true;
			}
		}
		int staged = stagedUber + DirectMeshletUploads.pending();
		int startOffset = n > 0 ? (int) (budget.frameSequence() % n) : 0;
		boolean overflow = staged > remainingBudget;
		int completed = 0;
		TerrainUploadQueue queue = gauntlet$uploads;
		if (queue == null) gauntlet$uploads = queue = new TerrainUploadQueue();
		boolean expiredHeaps = UberGpuBufferHysteresis.hasExpiredFreeHeaps(System.nanoTime());
		if (stagedUber == 0 && !expiredHeaps && !anySkipped) {
			try {
				if (overflow) {
					DirectMeshletUploads.collect(queue);
					queue.pick(remainingBudget);
				} else {
					queue.clear();
				}
				long directStart = DirectMeshletUploads.hasPending() ? System.nanoTime() : 0L;
				completed = DirectMeshletUploads.drain(overflow ? queue : null, DirectMeshletPolicy.epoch());
				if (directStart != 0L) budget.recordStreamingWork(directStart, System.nanoTime());
			} finally {
				if (overflow) queue.finish(completed);
				Arrays.fill(GAUNTLET$ROTATED_LAYERS, 0, n, null);
			}
			ci.cancel();
			return;
		}
		GpuDevice device = RenderSystem.getDevice();
		try (StagingBuffer.Uploader uploader = this.stagingBuffer.startUploading(device.createCommandEncoder())) {
			int selected = -1;
			if (overflow) {
				for (int i = 0; i < n; i++) {
					var pair = (TerrainSectionUberBuffersAccessor) GAUNTLET$ROTATED_LAYERS[i];
					((UberGpuBufferBudgetControl) pair.getGauntletVertexBuffer()).gauntlet$collectStaged(queue, 1 << i);
					((UberGpuBufferBudgetControl) pair.getGauntletIndexBuffer()).gauntlet$collectStaged(queue, 1 << i);
				}
				// Meshlet tickets rank with the same mesh's staged TRANSLUCENT data, so a section's
				// layers are admitted, and swap in, together. Their bits are layer ordinals, which
				// match the uber-buffer order of the enum-keyed map.
				DirectMeshletUploads.collect(queue);
				selected = queue.pick(remainingBudget);
			} else {
				queue.clear();
			}
			long directStart = DirectMeshletUploads.hasPending() ? System.nanoTime() : 0L;
			completed |= DirectMeshletUploads.drain(overflow ? queue : null, DirectMeshletPolicy.epoch());
			if (directStart != 0L) budget.recordStreamingWork(directStart, System.nanoTime());
			for (int layerIdx = 0; layerIdx < n; layerIdx++) {
				int layer = (layerIdx + startOffset) % n;
				Object raw = GAUNTLET$ROTATED_LAYERS[layer];
				TerrainSectionUberBuffersAccessor buffers = (TerrainSectionUberBuffersAccessor) raw;
				UberGpuBuffer<?> vBuf = buffers.getGauntletVertexBuffer();
				UberGpuBuffer<?> iBuf = buffers.getGauntletIndexBuffer();
				UberGpuBufferBudgetControl vCtrl = (UberGpuBufferBudgetControl) vBuf;
				UberGpuBufferBudgetControl iCtrl = (UberGpuBufferBudgetControl) iBuf;
				int vStaged = vCtrl.gauntlet$stagedCount();
				int iStaged = iCtrl.gauntlet$stagedCount();
				if (vStaged == 0 && iStaged == 0) {
					if (expiredHeaps || vCtrl.gauntlet$hasSkippedStaged()) {
						vBuf.uploadStagedAllocations(device, uploader);
					}
					if (expiredHeaps || iCtrl.gauntlet$hasSkippedStaged()) {
						iBuf.uploadStagedAllocations(device, uploader);
					}
					continue;
				}
				boolean chosen = (selected & (1 << layer)) != 0;
				if (!chosen && !expiredHeaps && !vCtrl.gauntlet$hasSkippedStaged() && !iCtrl.gauntlet$hasSkippedStaged()) {
					continue;
				}
				if (!emergency && completed != 0 && budget.remainingStreamingHeadroomNs(System.nanoTime()) <= 0L) {
					break;
				}
				boolean createdNewHeap;
				try {
					if (overflow) {
						vCtrl.gauntlet$deferUnselected(queue);
						iCtrl.gauntlet$deferUnselected(queue);
					}
					long t0 = System.nanoTime();
					createdNewHeap = vBuf.uploadStagedAllocations(device, uploader);
					// The index buffer can create its own (32 MiB) heap independently of the
					// vertex buffer's result — count it so heap-creation bursts stay capped at
					// one per frame.
					createdNewHeap |= iBuf.uploadStagedAllocations(device, uploader);
					budget.recordStreamingWork(t0, System.nanoTime());
				} finally {
					if (overflow) {
						vCtrl.gauntlet$restoreDeferred();
						iCtrl.gauntlet$restoreDeferred();
					}
				}
				if (chosen) completed |= 1 << layer;
				if (createdNewHeap && !emergency) {
					break;
				}
			}
		} finally {
			if (overflow) queue.finish(completed);
			Arrays.fill(GAUNTLET$ROTATED_LAYERS, 0, n, null);
		}
		ci.cancel();
	}

	/** Releases the batcher's indirect command buffers and drops its frame plan with the dispatcher. */
	@Inject(method = "dispose", at = @At("HEAD"))
	private void gauntlet$releaseBatcher(CallbackInfo ci) {
		DirectMeshletUploads.clear();
		Arrays.fill(GAUNTLET$ROTATED_LAYERS, null);
		gauntlet$uploads = null;
		TerrainUploadQueue.clearEdits();
		UberGpuBufferHysteresis.clear();
		ChunkRenderBatcher.get().release();
		ExecutorService pool = gauntlet$dedicatedChunkPool;
		gauntlet$dedicatedChunkPool = null;
		if (pool != null) {
			// Non-blocking: vanilla's shared executor is never shut down here, only our dedicated
			// pool. Its wakeup gate ignores late reschedules.
			pool.shutdown();
		}
	}

	@Override
	public int gauntlet$epoch() {
		return gauntlet$epoch;
	}
}
