package com.vanadium.mixin.client.terrain;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.terrain.DirectMeshletPolicy;
import com.vanadium.render.terrain.DirectMeshletUploads;
import com.vanadium.render.terrain.SlabStagingBuffer;
import com.vanadium.render.terrain.TerrainUploadQueue;
import com.vanadium.core.pacing.FrameBudgetPacer;
import com.vanadium.core.terrain.StagingUploadBudget;
import com.vanadium.mixin.client.backend.StagingBufferUsageAccessor;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.vanadium.render.pacing.StagingFlushState;
import com.vanadium.render.terrain.ChunkRenderBatcher;
import com.vanadium.render.terrain.SectionDispatcherEpoch;
import com.vanadium.render.terrain.SectionMeshRenderCache;
import com.vanadium.render.terrain.UberGpuBufferBudgetControl;
import com.vanadium.render.terrain.UberGpuBufferHysteresis;
import com.vanadium.render.terrain.UberGpuBufferSlot;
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
import com.vanadium.core.terrain.ChunkBuildExecutor;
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

	@Unique private int vanadium$epoch;
	@Unique private TerrainUploadQueue vanadium$uploads;
	@Unique private ExecutorService vanadium$dedicatedChunkPool;
	@Unique private long vanadium$uploadStartNs;

	@Unique private static final AtomicLong VANADIUM$CHUNK_BUILD_THREAD = new AtomicLong();
	// Reusable rotated layer order for the paced upload (<= 4 layers; render-thread confined).
	@Unique private static final Object[] VANADIUM$ROTATED_LAYERS = new Object[8];
	// Default fallback capacity if StagingBuffer.getWriteBuffer() is null; live watermarks are
	// computed as 35% / 50% / 65% of the actual active write-buffer capacity (which is 51.38 MiB
	// per ring slice on persistently-mapped OpenGL vs 102.76 MiB on CPU-staged Vulkan).
	@Unique private static final long VANADIUM$DEFAULT_STAGING_CAPACITY = 102_760_448L;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$tagUberBuffers(TracingExecutor executor, RenderBuffers renderBuffers, SectionCompiler sectionCompiler,
										 Consumer<SectionRenderDispatcher.RenderSection> onSectionMeshUpdate, CallbackInfo ci) {
		vanadium$swapInConfiguredChunkBuilderPool();
		int epoch = NEXT_EPOCH.getAndIncrement();
		for (Map.Entry<ChunkSectionLayer, Object> entry : chunkUberBuffers.entrySet()) {
			if (!(entry.getValue() instanceof TerrainSectionUberBuffersAccessor buffers)
				|| !(buffers.getVanadiumVertexBuffer() instanceof UberGpuBufferSlot vertex)
				|| !(buffers.getVanadiumIndexBuffer() instanceof UberGpuBufferSlot index)) {
				return; // leave epoch at 0: fast path disabled for this dispatcher
			}
			int layer = entry.getKey().ordinal();
			vertex.vanadium$assignSlot(SectionMeshRenderCache.vertexSlot(layer), epoch);
			index.vanadium$assignSlot(SectionMeshRenderCache.indexSlot(layer), epoch);
		}
		vanadium$epoch = epoch;
	}

	@Shadow @Final private SectionBufferBuilderPool bufferPool;
	@Shadow public abstract boolean isQueueEmpty();

	@Unique
	private void vanadium$swapInConfiguredChunkBuilderPool() {
		int configured = VanadiumCommon.config().chunkBuilderThreads;
		try {
			int threads = ChunkBuildExecutor.threads(configured, bufferPool.getFreeBufferCount(),
				Runtime.getRuntime().availableProcessors());
			if (configured == 0) {
				int autoCap = Integer.getInteger("vanadium.chunkBuildAutoCap", 0);
				if (autoCap > 0 && threads > autoCap) {
					threads = autoCap;
				}
			}
			ChunkBuildExecutor pool = new ChunkBuildExecutor(threads, r -> {
				Thread t = new Thread(() -> {
					com.vanadium.platform.Win32DisplayRuntime.configureBackgroundWorkerThread();
					try {
						r.run();
					} finally {
						com.vanadium.platform.Win32DisplayRuntime.unregisterBackgroundWorkerThread();
					}
				}, "Vanadium-ChunkBuild-" + VANADIUM$CHUNK_BUILD_THREAD.incrementAndGet());
				t.setDaemon(true);
				t.setPriority(Thread.NORM_PRIORITY - 1);
				return t;
			}, () -> !isQueueEmpty());
			this.vanadium$dedicatedChunkPool = pool;
			this.executor = new TracingExecutor(pool);
		} catch (Throwable t) {
			// Fail-soft: keep vanilla's shared executor rather than breaking chunk building.
			this.vanadium$dedicatedChunkPool = null;
			VanadiumCommon.LOGGER.debug("Dedicated chunk builder pool unavailable: {}", t.toString());
		}
	}

	@Redirect(method = "<init>", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/vertex/StagingBuffer;create(Ljava/lang/String;Lcom/mojang/blaze3d/systems/GpuDevice;I)Lcom/mojang/blaze3d/vertex/StagingBuffer;"))
	private StagingBuffer vanadium$slabStaging(String name, GpuDevice device, int size) {
		return SlabStagingBuffer.create(name, device, size);
	}

	@Inject(method = "uploadTerrainBuffersToGpu", at = @At("HEAD"), cancellable = true)
	private void vanadium$pacedUploadTerrainBuffers(CallbackInfo ci) {
		long uplStart = FrameStallDiagnostics.isEnabled() ? System.nanoTime() : 0L;
		vanadium$uploadStartNs = uplStart;
		if (this.stagingBuffer instanceof SlabStagingBuffer slabs) {
			slabs.frameTick(RenderSystem.getDevice().createCommandEncoder());
		}
		DirectMeshletPolicy.update();
		if (!VanadiumCommon.config().framePacerAdaptiveUploadBudget) {
			DirectMeshletUploads.drain(null, DirectMeshletPolicy.epoch());
			return;
		}
		int totalStaged = 0;
		boolean anySkipped = false;
		for (Object raw : chunkUberBuffers.values()) {
			if (!(raw instanceof TerrainSectionUberBuffersAccessor buffers)
				|| !(buffers.getVanadiumVertexBuffer() instanceof UberGpuBufferBudgetControl vCtrl)
				|| !(buffers.getVanadiumIndexBuffer() instanceof UberGpuBufferBudgetControl iCtrl)) {
				return;
			}
			totalStaged += vCtrl.vanadium$stagedCount() + iCtrl.vanadium$stagedCount();
			if (!anySkipped && (vCtrl.vanadium$hasSkippedStaged() || iCtrl.vanadium$hasSkippedStaged())) {
				anySkipped = true;
			}
		}
		if (totalStaged == 0 && !DirectMeshletUploads.hasPending()) {
			if (vanadium$uploads != null) vanadium$uploads.clear();
			if (!anySkipped && !UberGpuBufferHysteresis.hasExpiredFreeHeaps(System.nanoTime())) {
				vanadium$uploadStartNs = 0L;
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
			this.vanadium$pacedUploadBody(ci);
		} finally {
			if (!heldLock) {
				this.copyLock.unlock();
			}
			if (ci.isCancelled() && uplStart != 0L) {
				vanadium$uploadStartNs = 0L;
				FrameStallDiagnostics.addUploadNs(System.nanoTime() - uplStart);
			}
		}
	}

	@Inject(method = "uploadTerrainBuffersToGpu", at = @At("RETURN"))
	private void vanadium$endUploadTerrainBuffersDiag(CallbackInfo ci) {
		long start = vanadium$uploadStartNs;
		vanadium$uploadStartNs = 0L;
		if (start != 0L) {
			FrameStallDiagnostics.addUploadNs(System.nanoTime() - start);
		}
	}

	@Unique
	private static int vanadium$headroomLadder(long remNs, long hiNs, long midNs, long lowNs, int hi, int mid, int low) {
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
	private void vanadium$pacedUploadBody(CallbackInfo ci) {
		VanadiumPacerRuntime.beginFrameStreamingBudget();
		FrameBudgetPacer budget = VanadiumPacerRuntime.budget();
		boolean capped = budget.effectiveTargetFps() > 0;
		long remNs = budget.remainingStreamingHeadroomNs(System.nanoTime());
		// Split capped vs uncapped headroom ladders: capped frames keep tight layer budgets to
		// protect the target present deadline, while uncapped frames admit larger batches (24/12/6)
		// so normal streaming bursts finish quickly and preserve ChunkRenderBatcher plan reuse
		// while still bounding giant multi-millisecond upload avalanches.
		int remainingBudget = capped
			? vanadium$headroomLadder(remNs, 1_200_000L, 500_000L, 150_000L, 12, 6, 3)
			: vanadium$headroomLadder(remNs, 1_200_000L, 500_000L, 150_000L, 24, 12, 6);
		if (budget.sharingOptionalWork() && VanadiumPacerRuntime.frameHadGameTick()) {
			remainingBudget = Math.min(remainingBudget, remNs > 100_000L ? 2 : 1);
		}
		double frameMs = budget.meanFrameMs();
		remainingBudget = Math.max(remainingBudget, StagingUploadBudget.slowFrameFloor(frameMs));
		// Without time to spare, a pass may still take a small part of a long frame.
		long passEndNs = System.nanoTime() + (long) (Math.min(frameMs, 120) * 50_000);
		long stagingOffset;
		long stagingCap;
		if (this.stagingBuffer instanceof SlabStagingBuffer slabs) {
			stagingOffset = slabs.liveBytes();
			stagingCap = slabs.capacityBytes();
		} else {
			StagingBufferUsageAccessor stagingAcc = (StagingBufferUsageAccessor) (Object) this.stagingBuffer;
			stagingOffset = stagingAcc.vanadium$nextWriteOffset();
			ByteBuffer writeBuf = stagingAcc.vanadium$getWriteBuffer();
			stagingCap = (writeBuf != null && writeBuf.capacity() > 0)
				? (long) writeBuf.capacity()
				: VANADIUM$DEFAULT_STAGING_CAPACITY;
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
			VANADIUM$ROTATED_LAYERS[n++] = raw;
			TerrainSectionUberBuffersAccessor buffers = (TerrainSectionUberBuffersAccessor) raw;
			UberGpuBufferBudgetControl vCtrl = (UberGpuBufferBudgetControl) buffers.getVanadiumVertexBuffer();
			UberGpuBufferBudgetControl iCtrl = (UberGpuBufferBudgetControl) buffers.getVanadiumIndexBuffer();
			stagedUber += vCtrl.vanadium$stagedCount() + iCtrl.vanadium$stagedCount();
			if (!anySkipped && (vCtrl.vanadium$hasSkippedStaged() || iCtrl.vanadium$hasSkippedStaged())) {
				anySkipped = true;
			}
		}
		int staged = stagedUber + DirectMeshletUploads.pending();
		int startOffset = n > 0 ? (int) (budget.frameSequence() % n) : 0;
		boolean overflow = staged > remainingBudget;
		int completed = 0;
		TerrainUploadQueue queue = vanadium$uploads;
		if (queue == null) vanadium$uploads = queue = new TerrainUploadQueue();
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
				if (overflow) {
					queue.finish(completed);
					if (queue.hasBacklog()) budget.recordUploadBacklog();
				}
				Arrays.fill(VANADIUM$ROTATED_LAYERS, 0, n, null);
			}
			ci.cancel();
			return;
		}
		GpuDevice device = RenderSystem.getDevice();
		try (StagingBuffer.Uploader uploader = this.stagingBuffer.startUploading(device.createCommandEncoder())) {
			int selected = -1;
			if (overflow) {
				for (int i = 0; i < n; i++) {
					var pair = (TerrainSectionUberBuffersAccessor) VANADIUM$ROTATED_LAYERS[i];
					((UberGpuBufferBudgetControl) pair.getVanadiumVertexBuffer()).vanadium$collectStaged(queue, 1 << i);
					((UberGpuBufferBudgetControl) pair.getVanadiumIndexBuffer()).vanadium$collectStaged(queue, 1 << i);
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
				Object raw = VANADIUM$ROTATED_LAYERS[layer];
				TerrainSectionUberBuffersAccessor buffers = (TerrainSectionUberBuffersAccessor) raw;
				UberGpuBuffer<?> vBuf = buffers.getVanadiumVertexBuffer();
				UberGpuBuffer<?> iBuf = buffers.getVanadiumIndexBuffer();
				UberGpuBufferBudgetControl vCtrl = (UberGpuBufferBudgetControl) vBuf;
				UberGpuBufferBudgetControl iCtrl = (UberGpuBufferBudgetControl) iBuf;
				int vStaged = vCtrl.vanadium$stagedCount();
				int iStaged = iCtrl.vanadium$stagedCount();
				if (vStaged == 0 && iStaged == 0) {
					if (expiredHeaps || vCtrl.vanadium$hasSkippedStaged()) {
						vBuf.uploadStagedAllocations(device, uploader);
					}
					if (expiredHeaps || iCtrl.vanadium$hasSkippedStaged()) {
						iBuf.uploadStagedAllocations(device, uploader);
					}
					continue;
				}
				boolean chosen = (selected & (1 << layer)) != 0;
				if (!chosen && !expiredHeaps && !vCtrl.vanadium$hasSkippedStaged() && !iCtrl.vanadium$hasSkippedStaged()) {
					continue;
				}
				if (!emergency && completed != 0 && System.nanoTime() >= passEndNs
						&& budget.remainingStreamingHeadroomNs(System.nanoTime()) <= 0L) {
					// Even a small batch can run out of time between layers.
					if (!overflow) budget.recordUploadBacklog();
					break;
				}
				boolean createdNewHeap;
				try {
					if (overflow) {
						vCtrl.vanadium$deferUnselected(queue);
						iCtrl.vanadium$deferUnselected(queue);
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
						vCtrl.vanadium$restoreDeferred();
						iCtrl.vanadium$restoreDeferred();
					}
				}
				if (chosen) completed |= 1 << layer;
				stagedUber -= vStaged + iStaged;
				if (createdNewHeap && !emergency) {
					if (!overflow && stagedUber > 0) budget.recordUploadBacklog();
					break;
				}
			}
		} finally {
			if (overflow) {
				queue.finish(completed);
				if (queue.hasBacklog()) budget.recordUploadBacklog();
			}
			Arrays.fill(VANADIUM$ROTATED_LAYERS, 0, n, null);
		}
		ci.cancel();
	}

	/** Releases the batcher's indirect command buffers and drops its frame plan with the dispatcher. */
	@Inject(method = "dispose", at = @At("HEAD"))
	private void vanadium$releaseBatcher(CallbackInfo ci) {
		DirectMeshletUploads.clear();
		Arrays.fill(VANADIUM$ROTATED_LAYERS, null);
		vanadium$uploads = null;
		TerrainUploadQueue.clearEdits();
		UberGpuBufferHysteresis.clear();
		ChunkRenderBatcher.get().release();
		ExecutorService pool = vanadium$dedicatedChunkPool;
		vanadium$dedicatedChunkPool = null;
		if (pool != null) {
			// Non-blocking: vanilla's shared executor is never shut down here, only our dedicated
			// pool. Its wakeup gate ignores late reschedules.
			pool.shutdown();
		}
	}

	@Override
	public int vanadium$epoch() {
		return vanadium$epoch;
	}
}
