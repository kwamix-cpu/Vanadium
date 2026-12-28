package com.vanadium.mixin.client.terrain;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.diagnostics.MixinHealth;
import com.vanadium.core.pacing.FrameBudgetPacer;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.vanadium.render.terrain.SectionUpdateTrackerFrameCache;
import com.vanadium.render.terrain.TerrainTopology;
import com.vanadium.render.terrain.vulkan.VulkanMeshTerrainEngine;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongConsumer;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterators;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import net.minecraft.client.Camera;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import com.vanadium.render.terrain.FlatGraphAccess;
import com.vanadium.render.terrain.TerrainUploadQueue;
import com.vanadium.render.terrain.RegionSnapshotCache;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.ChunkLoadingRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Two complementary optimizations for the {@code sectionUpdates} loop in {@link LevelExtractor#extract}:
 * <ol>
 *   <li><b>O(1) steady-frame skip</b>: when no {@code SectionDirtyState} has become dirty and
 *       {@code visibleSections} is unchanged since the last clean scan, skips both
 *       {@code new RenderRegionCache()} and the 2,000+ element {@code visibleSections} walk.</li>
 *   <li><b>Unified single-deadline streaming cap</b>: shares one per-frame deadline with terrain
 *       mesh uploads via {@link VanadiumPacerRuntime#currentStreamingDeadlineNs()}, prioritizing
 *       player-driven block edits (unconditional bypass) and nearby sections ({@code <= 2} sections
 *       from camera) while preventing non-player snapshot bursts from blowing the frame budget.</li>
 * </ol>
 * Uses plain primitive instance fields (render-thread-only, non-reentrant) rather than MixinExtras
 * {@code @Share} local-ref wrappers so C2 inlines {@code budgetNonPlayerSectionSnapshots} cleanly
 * into {@code extract}'s hot visible-section loop with zero per-frame allocations.
 */
@Mixin(LevelExtractor.class)
abstract class LevelExtractorSectionUpdatesMixin {
	@Unique private static final int VANADIUM$NEAR_SECTION_RADIUS = 2;
	@Unique private static final int VANADIUM$FLIGHT_CONE_RADIUS = 4;
	@Unique private static final double VANADIUM$FAST_FLIGHT_SPEED_BPS = 12.0;
	@Unique private static final double VANADIUM$FLIGHT_CONE_COS = 0.6;
	@Unique private static final int VANADIUM$NEAR_FLOOR_CAPPED = 2;
	@Unique private static final int VANADIUM$NEAR_FLOOR_UNCAPPED = 4;
	@Unique private static final RenderRegionCache VANADIUM$EMPTY_CACHE = new RenderRegionCache();

	@Shadow @Final private LevelRenderer levelRenderer;
	@Shadow private ClientLevel level;
	@Unique private long vanadium$lastLoaded, vanadium$lastFrontier, vanadium$loaded, vanadium$frontier;
	@Unique private long vanadium$expectedLoaded, vanadium$expectedFrontier;
	@Unique private RenderRegionCache vanadium$pooled;

	@Unique
	private long vanadium$frontierEpoch() {
		return (Object) levelRenderer.sectionOcclusionGraph() instanceof FlatGraphAccess access
			? access.vanadium$expectedChunksEpoch() : -1;
	}

	@Unique
	private boolean vanadium$epochsMatch() {
		return vanadium$frontier >= 0 && vanadium$loaded == TerrainTopology.loadedChunksEpoch()
			&& vanadium$frontier == vanadium$frontierEpoch();
	}
	@Shadow @Final private LevelRenderState levelRenderState;
	@Shadow private @Nullable SectionUpdateTracker sectionUpdateTracker;

	@Unique private @Nullable LongCollection vanadium$lastExpected;
	@Unique private int vanadium$lastExpectedSize = -1;
	@Unique private @Nullable LongOpenHashSet vanadium$lastAddedA;
	@Unique private @Nullable LongOpenHashSet vanadium$lastAddedB;
	@Unique private boolean vanadium$lastExpectedClean;

	@Unique private @Nullable SectionUpdateTracker vanadium$lastCleanTracker;
	@Unique private long vanadium$lastCleanDirtyEpoch = Long.MIN_VALUE;
	@Unique private long vanadium$lastCleanVisEpoch = Long.MIN_VALUE;
	@Unique private int vanadium$lastCleanVisSize = -1;
	// Content fingerprint of the visible list at the last clean scan; when the digest mixins are
	// applied it replaces the (vEpoch, vSize) check so rotation frames whose refilled list is
	// content-identical still skip the walk.
	@Unique private long vanadium$lastCleanDigest1;
	@Unique private long vanadium$lastCleanDigest2;
	@Unique private int vanadium$lastCleanDigestSize;

	@Unique private boolean vanadium$skipScan;
	@Unique private long vanadium$dirtyEpochBefore;
	@Unique private long vanadium$visEpochBefore;
	@Unique private int vanadium$visSizeBefore;
	@Unique private boolean vanadium$sawDirty;
	@Unique private boolean vanadium$streamingBudgetActive;
	@Unique private boolean vanadium$nonPlayerBudgetExhausted;
	@Unique private @Nullable FrameBudgetPacer vanadium$frameBudget;
	@Unique private boolean vanadium$reserveUploadSlice;
	@Unique private int vanadium$nearPriorityFloor;
	@Unique private int vanadium$camSectionX;
	@Unique private int vanadium$camSectionY;
	@Unique private int vanadium$camSectionZ;
	@Unique private double vanadium$prevCamX;
	@Unique private double vanadium$prevCamY;
	@Unique private double vanadium$prevCamZ;
	@Unique private long vanadium$prevCamNs;
	@Unique private boolean vanadium$fastFlightActive;
	@Unique private double vanadium$flightDirX;
	@Unique private double vanadium$flightDirY;
	@Unique private double vanadium$flightDirZ;
	// Lazily allocated real region cache: vanilla allocates one per extract call, but only the
	// first dirty section's createRegion ever uses it, so clean frames (including rotation frames
	// whose walk still runs) need no allocation at all. Lives exactly one extract call.
	@Unique private @Nullable RenderRegionCache vanadium$realRegionCache;
	// Single-pass dirty-only scratch list collected during checkCleanAndSkipCacheAlloc so vanilla's
	// visibleSections loop iterates only the dirty subset (never double-walking clean sections).
	@Unique private final ObjectArrayList<SectionRenderDispatcher.RenderSection> vanadium$dirtyScratch =
		new ObjectArrayList<>();
	@Unique private boolean vanadium$useDirtyScratch;

	// Vanilla drops its tracker here; drop ours too so a disconnected world's per-section dirty
	// state is not pinned until the next world's first extract. Only compared by identity, so
	// clearing it just forces one full walk, which a new tracker forces anyway.
	@Inject(method = {"setLevel", "allChanged"}, at = @At("HEAD"))
	private void vanadium$forgetCleanTrackerOnReset(CallbackInfo ci) {
		this.vanadium$lastCleanTracker = null;
		this.vanadium$prevCamNs = 0L;
		this.vanadium$fastFlightActive = false;
		this.vanadium$lastExpected = null;
		this.vanadium$lastExpectedSize = -1;
		this.vanadium$lastAddedA = null;
		this.vanadium$lastAddedB = null;
		this.vanadium$lastExpectedClean = false;
	}

	/**
	 * Avoids scanning every frontier chunk in {@code SectionOcclusionGraph.sectionsWaitingForChunkLoads}
	 * on steady frames when no new chunks loaded and the graph/storage have not changed (particularly
	 * heavy on multiplayer servers where server view-distance is smaller than client render distance).
	 * When a few chunks just loaded, probes only {@code addedLoadedChunks} against {@code expected}.
	 */
	@WrapOperation(
		method = "extract",
		at = @At(
			value = "INVOKE",
			target = "Lit/unimi/dsi/fastutil/longs/LongCollection;forEach(Lit/unimi/dsi/fastutil/longs/LongConsumer;)V"
		),
		require = 1
	)
	private void vanadium$skipCleanExpectedChunksScan(
		LongCollection expected,
		LongConsumer action,
		Operation<Void> original
	) {
		if (!VanadiumCommon.config().terrainFastFrustumAndGrid) {
			original.call(expected, action);
			return;
		}
		long loaded = TerrainTopology.loadedChunksEpoch(), frontier = vanadium$frontierEpoch();
		boolean stable = frontier >= 0 && frontier == vanadium$expectedFrontier && loaded == vanadium$expectedLoaded;
		vanadium$expectedLoaded = loaded;
		vanadium$expectedFrontier = frontier;
		int size = expected.size();
		if (size == 0) {
			this.vanadium$lastExpected = expected;
			this.vanadium$lastExpectedSize = 0;
			this.vanadium$lastExpectedClean = true;
			return;
		}
		ChunkLoadingRenderState loading = this.levelRenderState.chunkLoadingRenderState;
		LongOpenHashSet added = loading.addedLoadedChunks;
		boolean sameStorage = added == this.vanadium$lastAddedA || added == this.vanadium$lastAddedB;
		if (stable && this.vanadium$lastExpectedClean
			&& expected == this.vanadium$lastExpected
			&& size == this.vanadium$lastExpectedSize
			&& sameStorage) {
			if (added.isEmpty()) {
				return;
			}
			if (expected instanceof LongSet expectedSet && added.size() < size) {
				LongIterator it = added.iterator();
				while (it.hasNext()) {
					long chunkPos = it.nextLong();
					if (expectedSet.contains(chunkPos)) {
						action.accept(chunkPos);
					}
				}
				this.vanadium$lastExpectedClean = loading.loadedExpectedChunks.isEmpty();
				return;
			}
		}
		original.call(expected, action);
		this.vanadium$lastExpected = expected;
		this.vanadium$lastExpectedSize = size;
		if (!sameStorage) {
			if (this.vanadium$lastAddedA == null) {
				this.vanadium$lastAddedA = added;
			} else if (this.vanadium$lastAddedB == null) {
				this.vanadium$lastAddedB = added;
			} else {
				// Storage was replaced (e.g. updateViewRadius): reset both double-buffer slots.
				this.vanadium$lastAddedA = added;
				this.vanadium$lastAddedB = null;
			}
		}
		this.vanadium$lastExpectedClean = loading.loadedExpectedChunks.isEmpty();
	}

	@Unique private static volatile boolean vanadium$digestConfirmed;

	@Unique
	private static boolean vanadium$digestActive() {
		// Both contributors must be applied: the digest mixin maintains the rolling hashes and
		// TerrainLevelRendererChunkBatchMixin resets them at every clearVisibleSections. Once
		// confirmed applied, avoid repeated map lookups while preserving failure checks.
		if (vanadium$digestConfirmed) {
			return !MixinHealth.hasFailed("SectionOcclusionGraphDigestMixin");
		}
		boolean ready = MixinHealth.isApplied("SectionOcclusionGraphDigestMixin")
			&& MixinHealth.isApplied("TerrainLevelRendererChunkBatchMixin")
			&& !MixinHealth.hasFailed("SectionOcclusionGraphDigestMixin");
		if (ready) {
			vanadium$digestConfirmed = true;
		}
		return ready;
	}

	@WrapOperation(
		method = "extract",
		at = @At(value = "NEW", target = "()Lnet/minecraft/client/renderer/chunk/RenderRegionCache;")
	)
	private RenderRegionCache vanadium$checkCleanAndSkipCacheAlloc(
		Operation<RenderRegionCache> original,
		@Local(argsOnly = true) Camera camera
	) {
		if (camera != null) TerrainUploadQueue.updateCamera(camera);
		vanadium$loaded = TerrainTopology.loadedChunksEpoch();
		vanadium$frontier = vanadium$frontierEpoch();
		long dEpoch = TerrainTopology.dirtySections();
		long vEpoch = TerrainTopology.visibleSections();
		ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleList = this.levelRenderer.visibleSections();
		int vSize = visibleList.size();
		this.vanadium$dirtyEpochBefore = dEpoch;
		this.vanadium$visEpochBefore = vEpoch;
		this.vanadium$visSizeBefore = vSize;
		this.vanadium$sawDirty = false;
		this.vanadium$nonPlayerBudgetExhausted = false;
		// The cache and dirty scratch list are per-extract-call state; drop last call's references.
		this.vanadium$realRegionCache = null;
		this.vanadium$dirtyScratch.clear();
		this.vanadium$useDirtyScratch = false;

		boolean digestActive = vanadium$digestActive();
		boolean cleanList = digestActive
			? TerrainTopology.visibleSectionsDigest1 == this.vanadium$lastCleanDigest1
				&& TerrainTopology.visibleSectionsDigest2 == this.vanadium$lastCleanDigest2
				&& TerrainTopology.visibleSectionsDigestSize == this.vanadium$lastCleanDigestSize
				&& TerrainTopology.visibleSectionsDigestSize == vSize
			: vEpoch == this.vanadium$lastCleanVisEpoch && vSize == this.vanadium$lastCleanVisSize;
		if (VanadiumCommon.config().terrainFastFrustumAndGrid && this.sectionUpdateTracker != null) {
			if (this.sectionUpdateTracker == this.vanadium$lastCleanTracker
				&& vanadium$frontier >= 0 && vanadium$frontier == vanadium$lastFrontier
				&& vanadium$loaded == vanadium$lastLoaded
				&& dEpoch == this.vanadium$lastCleanDirtyEpoch
				&& cleanList) {
				this.vanadium$skipScan = true;
				this.vanadium$streamingBudgetActive = false;
				this.vanadium$frameBudget = null;
				return VANADIUM$EMPTY_CACHE;
			}
			// Single-pass register-hoisted scan over visibleSections.elements(): collects only
			// dirty sections in exact visibleSections order. If empty, skips beginExtractFrame,
			// streaming budget setup, and vanilla's loop entirely; if non-empty, vanilla's loop
			// iterates only the dirty subset (eliminating the double-walk on dirty/border frames).
			if (this.sectionUpdateTracker instanceof SectionUpdateTrackerFrameCache fc
				&& fc.vanadium$collectDirtyVisible(this.levelRenderer.viewArea(), visibleList.elements(),
					vSize, this.vanadium$dirtyScratch)) {
				if (this.vanadium$dirtyScratch.isEmpty()) {
					this.vanadium$skipScan = true;
					this.vanadium$streamingBudgetActive = false;
					this.vanadium$frameBudget = null;
					if (vanadium$epochsMatch() && TerrainTopology.dirtySections() == dEpoch) {
						vanadium$lastLoaded = vanadium$loaded;
						vanadium$lastFrontier = vanadium$frontier;
						this.vanadium$lastCleanTracker = this.sectionUpdateTracker;
						this.vanadium$lastCleanDirtyEpoch = dEpoch;
						this.vanadium$lastCleanVisEpoch = vEpoch;
						this.vanadium$lastCleanVisSize = vSize;
						this.vanadium$lastCleanDigest1 = TerrainTopology.visibleSectionsDigest1;
						this.vanadium$lastCleanDigest2 = TerrainTopology.visibleSectionsDigest2;
						this.vanadium$lastCleanDigestSize = TerrainTopology.visibleSectionsDigestSize;
					} else {
						this.vanadium$lastCleanTracker = null;
					}
					return VANADIUM$EMPTY_CACHE;
				}
				this.vanadium$useDirtyScratch = true;
			}
		}
		this.vanadium$skipScan = false;
		if (this.sectionUpdateTracker instanceof SectionUpdateTrackerFrameCache frameCache) {
			frameCache.vanadium$beginExtractFrame();
		}

		BlockPos camPos = camera != null ? camera.blockPosition() : BlockPos.ZERO;
		this.vanadium$camSectionX = SectionPos.blockToSectionCoord(camPos.getX());
		this.vanadium$camSectionY = SectionPos.blockToSectionCoord(camPos.getY());
		this.vanadium$camSectionZ = SectionPos.blockToSectionCoord(camPos.getZ());
		this.vanadium$fastFlightActive = false;
		if (camera != null) {
			var pos = camera.position();
			long nowNs = System.nanoTime();
			long prevNs = this.vanadium$prevCamNs;
			if (prevNs != 0L) {
				long dtNs = nowNs - prevNs;
				if (dtNs > 100_000L && dtNs < 500_000_000L) {
					double vx = pos.x - this.vanadium$prevCamX;
					double vy = pos.y - this.vanadium$prevCamY;
					double vz = pos.z - this.vanadium$prevCamZ;
					double distSq = vx * vx + vy * vy + vz * vz;
					double minDist = VANADIUM$FAST_FLIGHT_SPEED_BPS * (dtNs * 1.0e-9);
					if (distSq > minDist * minDist && distSq < 10_000.0) {
						double invDist = 1.0 / Math.sqrt(distSq);
						this.vanadium$flightDirX = vx * invDist;
						this.vanadium$flightDirY = vy * invDist;
						this.vanadium$flightDirZ = vz * invDist;
						this.vanadium$fastFlightActive = true;
					}
				}
			}
			this.vanadium$prevCamX = pos.x;
			this.vanadium$prevCamY = pos.y;
			this.vanadium$prevCamZ = pos.z;
			this.vanadium$prevCamNs = nowNs;
		}

		if (VanadiumPacerRuntime.beginFrameStreamingBudget()) {
			FrameBudgetPacer pacer = VanadiumPacerRuntime.budget();
			this.vanadium$frameBudget = pacer;
			this.vanadium$streamingBudgetActive = true;
			this.vanadium$reserveUploadSlice = pacer.reserveUploadSlice(VulkanMeshTerrainEngine.get().isAvailable());
			int cappedFps = pacer.effectiveTargetFps();
			this.vanadium$nearPriorityFloor = pacer.sharingOptionalWork() && VanadiumPacerRuntime.frameHadGameTick()
				? 1 : cappedFps > 0 ? VANADIUM$NEAR_FLOOR_CAPPED : VANADIUM$NEAR_FLOOR_UNCAPPED;
		} else {
			this.vanadium$frameBudget = null;
			this.vanadium$streamingBudgetActive = false;
			this.vanadium$reserveUploadSlice = false;
			this.vanadium$nearPriorityFloor = VANADIUM$NEAR_FLOOR_UNCAPPED;
		}
		// No cache allocation here: it happens lazily on the first dirty section's createRegion.
		return VANADIUM$EMPTY_CACHE;
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	@WrapOperation(
		method = "extract",
		at = @At(
			value = "INVOKE",
			target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;iterator()Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"
		)
	)
	private ObjectListIterator vanadium$skipCleanVisibleWalk(ObjectArrayList list, Operation<ObjectListIterator> original) {
		if (this.vanadium$skipScan) {
			return ObjectIterators.EMPTY_ITERATOR;
		}
		if (this.vanadium$useDirtyScratch && list == this.levelRenderer.visibleSections()) {
			return this.vanadium$dirtyScratch.iterator();
		}
		return original.call(list);
	}

	@WrapOperation(
		method = "extract",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/chunk/RenderRegionCache;createRegion(Lnet/minecraft/client/multiplayer/ClientLevel;J)Lnet/minecraft/client/renderer/chunk/RenderSectionRegion;"
		)
	)
	private RenderSectionRegion vanadium$trackRegionSnapshot(
		RenderRegionCache cache,
		ClientLevel level,
		long sectionNode,
		Operation<RenderSectionRegion> original
	) {
		if (cache == VANADIUM$EMPTY_CACHE) {
			// First dirty section this frame: allocate the real cache now (clean frames never do).
			cache = this.vanadium$realRegionCache;
			if (cache == null) {
				cache = vanadium$pooled;
				if (cache == null) cache = new RenderRegionCache();
				if ((Object) cache instanceof RegionSnapshotCache snapshots) {
					vanadium$pooled = cache;
					snapshots.vanadium$clearCopies();
				}
				this.vanadium$realRegionCache = cache;
			}
		}
		if (!this.vanadium$streamingBudgetActive) {
			return original.call(cache, level, sectionNode);
		}
		long t0 = System.nanoTime();
		RenderSectionRegion region = original.call(cache, level, sectionNode);
		FrameBudgetPacer pacer = this.vanadium$frameBudget;
		long end = System.nanoTime();
		(pacer != null ? pacer : VanadiumPacerRuntime.budget()).recordStreamingWork(t0, end);
		if (FrameStallDiagnostics.isEnabled()) FrameStallDiagnostics.addRegionSnapshotNs(end - t0);
		return region;
	}

	@ModifyExpressionValue(
		method = "extract",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/SectionUpdateTracker$SectionDirtyState;isDirty()Z")
	)
	private boolean vanadium$budgetNonPlayerSectionSnapshots(
		boolean dirty,
		@Local SectionRenderDispatcher.RenderSection section,
		@Local SectionUpdateTracker.SectionDirtyState state
	) {
		if (!dirty) {
			return false;
		}
		if (section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED && sectionUpdateTracker != null
			&& !sectionUpdateTracker.hasAllNeighbors(level, section.getSectionNode())) return false;
		this.vanadium$sawDirty = true;
		if (!this.vanadium$streamingBudgetActive || state.isDirtyFromPlayer()) {
			return true;
		}
		FrameBudgetPacer pacer = this.vanadium$frameBudget;
		if (pacer == null) {
			pacer = this.vanadium$frameBudget = VanadiumPacerRuntime.budget();
		}
		if (this.vanadium$nonPlayerBudgetExhausted || pacer.drainingStaging()) {
			pacer.recordSnapshotThrottled();
			return false;
		}
		if (pacer.hasSnapshotStreamingHeadroom(this.vanadium$reserveUploadSlice)) {
			return true;
		}
		long node = section.getSectionNode();
		int dx = SectionPos.x(node) - this.vanadium$camSectionX;
		int dy = SectionPos.y(node) - this.vanadium$camSectionY;
		int dz = SectionPos.z(node) - this.vanadium$camSectionZ;
		boolean nearby = Math.abs(dx) <= VANADIUM$NEAR_SECTION_RADIUS
			&& Math.abs(dy) <= VANADIUM$NEAR_SECTION_RADIUS
			&& Math.abs(dz) <= VANADIUM$NEAR_SECTION_RADIUS;
		if (!nearby && this.vanadium$fastFlightActive
			&& Math.abs(dx) <= VANADIUM$FLIGHT_CONE_RADIUS
			&& Math.abs(dy) <= VANADIUM$FLIGHT_CONE_RADIUS
			&& Math.abs(dz) <= VANADIUM$FLIGHT_CONE_RADIUS) {
			double dot = dx * this.vanadium$flightDirX + dy * this.vanadium$flightDirY + dz * this.vanadium$flightDirZ;
			if (dot > 0.0) {
				double distSq = (double) dx * dx + (double) dy * dy + (double) dz * dz;
				nearby = dot * dot > (VANADIUM$FLIGHT_CONE_COS * VANADIUM$FLIGHT_CONE_COS) * distSq;
			}
		}
		int floor = nearby ? this.vanadium$nearPriorityFloor : 1;
		boolean allowed = pacer.allowSnapshotStreamingWork(floor, this.vanadium$reserveUploadSlice);
		if (!allowed && pacer.isSnapshotBudgetExhausted(this.vanadium$nearPriorityFloor, this.vanadium$reserveUploadSlice)) {
			this.vanadium$nonPlayerBudgetExhausted = true;
		}
		return allowed;
	}

	@Inject(
		method = "extract",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extractVisibleEntities(Lnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/culling/Frustum;Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/renderer/state/level/LevelRenderState;)V")
	)
	private void vanadium$recordCleanScan(CallbackInfo ci) {
		if ((Object) vanadium$realRegionCache instanceof RegionSnapshotCache snapshots) snapshots.vanadium$clearCopies();
		this.vanadium$realRegionCache = null;
		this.vanadium$dirtyScratch.clear();
		this.vanadium$useDirtyScratch = false;
		if (this.sectionUpdateTracker instanceof SectionUpdateTrackerFrameCache frameCache) {
			frameCache.vanadium$endExtractFrame();
		}
		if (this.vanadium$skipScan) {
			return;
		}
		if (!this.vanadium$sawDirty && vanadium$epochsMatch() && TerrainTopology.dirtySections() == this.vanadium$dirtyEpochBefore) {
			vanadium$lastLoaded = vanadium$loaded;
			vanadium$lastFrontier = vanadium$frontier;
			this.vanadium$lastCleanTracker = this.sectionUpdateTracker;
			this.vanadium$lastCleanDirtyEpoch = this.vanadium$dirtyEpochBefore;
			this.vanadium$lastCleanVisEpoch = this.vanadium$visEpochBefore;
			this.vanadium$lastCleanVisSize = this.vanadium$visSizeBefore;
			this.vanadium$lastCleanDigest1 = TerrainTopology.visibleSectionsDigest1;
			this.vanadium$lastCleanDigest2 = TerrainTopology.visibleSectionsDigest2;
			this.vanadium$lastCleanDigestSize = TerrainTopology.visibleSectionsDigestSize;
		} else {
			this.vanadium$lastCleanTracker = null;
		}
	}
}
