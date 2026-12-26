package com.gauntlet.mixin.client.terrain;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.diagnostics.MixinHealth;
import com.gauntlet.core.pacing.FrameBudgetPacer;
import com.gauntlet.render.pacing.GauntletPacerRuntime;
import com.gauntlet.render.terrain.SectionUpdateTrackerFrameCache;
import com.gauntlet.render.terrain.TerrainTopology;
import com.gauntlet.render.terrain.vulkan.VulkanMeshTerrainEngine;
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
import com.gauntlet.render.terrain.FlatGraphAccess;
import com.gauntlet.render.terrain.TerrainUploadQueue;
import com.gauntlet.render.terrain.RegionSnapshotCache;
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
 *   <li><b>Unified single-deadline streaming cap</b>: shares one per-frame deadline with Vulkan
 *       mesh uploads via {@link GauntletPacerRuntime#currentStreamingDeadlineNs()}, prioritizing
 *       player-driven block edits (unconditional bypass) and nearby sections ({@code <= 2} sections
 *       from camera) while preventing non-player snapshot bursts from blowing the frame budget.</li>
 * </ol>
 * Uses plain primitive instance fields (render-thread-only, non-reentrant) rather than MixinExtras
 * {@code @Share} local-ref wrappers so C2 inlines {@code budgetNonPlayerSectionSnapshots} cleanly
 * into {@code extract}'s hot visible-section loop with zero per-frame allocations.
 */
@Mixin(LevelExtractor.class)
abstract class LevelExtractorSectionUpdatesMixin {
	@Unique private static final int GAUNTLET$NEAR_SECTION_RADIUS = 2;
	@Unique private static final int GAUNTLET$FLIGHT_CONE_RADIUS = 4;
	@Unique private static final double GAUNTLET$FAST_FLIGHT_SPEED_BPS = 12.0;
	@Unique private static final double GAUNTLET$FLIGHT_CONE_COS = 0.6;
	@Unique private static final int GAUNTLET$NEAR_FLOOR_CAPPED = 2;
	@Unique private static final int GAUNTLET$NEAR_FLOOR_UNCAPPED = 4;
	@Unique private static final RenderRegionCache GAUNTLET$EMPTY_CACHE = new RenderRegionCache();

	@Shadow @Final private LevelRenderer levelRenderer;
	@Shadow private ClientLevel level;
	@Unique private long gauntlet$lastLoaded, gauntlet$lastFrontier, gauntlet$loaded, gauntlet$frontier;
	@Unique private long gauntlet$expectedLoaded, gauntlet$expectedFrontier;
	@Unique private RenderRegionCache gauntlet$pooled;

	@Unique
	private long gauntlet$frontierEpoch() {
		return (Object) levelRenderer.sectionOcclusionGraph() instanceof FlatGraphAccess access
			? access.gauntlet$expectedChunksEpoch() : -1;
	}

	@Unique
	private boolean gauntlet$epochsMatch() {
		return gauntlet$frontier >= 0 && gauntlet$loaded == TerrainTopology.loadedChunksEpoch()
			&& gauntlet$frontier == gauntlet$frontierEpoch();
	}
	@Shadow @Final private LevelRenderState levelRenderState;
	@Shadow private @Nullable SectionUpdateTracker sectionUpdateTracker;

	@Unique private @Nullable LongCollection gauntlet$lastExpected;
	@Unique private int gauntlet$lastExpectedSize = -1;
	@Unique private @Nullable LongOpenHashSet gauntlet$lastAddedA;
	@Unique private @Nullable LongOpenHashSet gauntlet$lastAddedB;
	@Unique private boolean gauntlet$lastExpectedClean;

	@Unique private @Nullable SectionUpdateTracker gauntlet$lastCleanTracker;
	@Unique private long gauntlet$lastCleanDirtyEpoch = Long.MIN_VALUE;
	@Unique private long gauntlet$lastCleanVisEpoch = Long.MIN_VALUE;
	@Unique private int gauntlet$lastCleanVisSize = -1;
	// Content fingerprint of the visible list at the last clean scan; when the digest mixins are
	// applied it replaces the (vEpoch, vSize) check so rotation frames whose refilled list is
	// content-identical still skip the walk.
	@Unique private long gauntlet$lastCleanDigest1;
	@Unique private long gauntlet$lastCleanDigest2;
	@Unique private int gauntlet$lastCleanDigestSize;

	@Unique private boolean gauntlet$skipScan;
	@Unique private long gauntlet$dirtyEpochBefore;
	@Unique private long gauntlet$visEpochBefore;
	@Unique private int gauntlet$visSizeBefore;
	@Unique private boolean gauntlet$sawDirty;
	@Unique private boolean gauntlet$streamingBudgetActive;
	@Unique private boolean gauntlet$nonPlayerBudgetExhausted;
	@Unique private @Nullable FrameBudgetPacer gauntlet$frameBudget;
	@Unique private boolean gauntlet$reserveVulkanUploadSlice;
	@Unique private int gauntlet$nearPriorityFloor;
	@Unique private int gauntlet$camSectionX;
	@Unique private int gauntlet$camSectionY;
	@Unique private int gauntlet$camSectionZ;
	@Unique private double gauntlet$prevCamX;
	@Unique private double gauntlet$prevCamY;
	@Unique private double gauntlet$prevCamZ;
	@Unique private long gauntlet$prevCamNs;
	@Unique private boolean gauntlet$fastFlightActive;
	@Unique private double gauntlet$flightDirX;
	@Unique private double gauntlet$flightDirY;
	@Unique private double gauntlet$flightDirZ;
	// Lazily allocated real region cache: vanilla allocates one per extract call, but only the
	// first dirty section's createRegion ever uses it, so clean frames (including rotation frames
	// whose walk still runs) need no allocation at all. Lives exactly one extract call.
	@Unique private @Nullable RenderRegionCache gauntlet$realRegionCache;
	// Single-pass dirty-only scratch list collected during checkCleanAndSkipCacheAlloc so vanilla's
	// visibleSections loop iterates only the dirty subset (never double-walking clean sections).
	@Unique private final ObjectArrayList<SectionRenderDispatcher.RenderSection> gauntlet$dirtyScratch =
		new ObjectArrayList<>();
	@Unique private boolean gauntlet$useDirtyScratch;

	// Vanilla drops its tracker here; drop ours too so a disconnected world's per-section dirty
	// state is not pinned until the next world's first extract. Only compared by identity, so
	// clearing it just forces one full walk, which a new tracker forces anyway.
	@Inject(method = {"setLevel", "allChanged"}, at = @At("HEAD"))
	private void gauntlet$forgetCleanTrackerOnReset(CallbackInfo ci) {
		this.gauntlet$lastCleanTracker = null;
		this.gauntlet$prevCamNs = 0L;
		this.gauntlet$fastFlightActive = false;
		this.gauntlet$lastExpected = null;
		this.gauntlet$lastExpectedSize = -1;
		this.gauntlet$lastAddedA = null;
		this.gauntlet$lastAddedB = null;
		this.gauntlet$lastExpectedClean = false;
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
	private void gauntlet$skipCleanExpectedChunksScan(
		LongCollection expected,
		LongConsumer action,
		Operation<Void> original
	) {
		if (!GauntletCommon.config().terrainFastFrustumAndGrid) {
			original.call(expected, action);
			return;
		}
		long loaded = TerrainTopology.loadedChunksEpoch(), frontier = gauntlet$frontierEpoch();
		boolean stable = frontier >= 0 && frontier == gauntlet$expectedFrontier && loaded == gauntlet$expectedLoaded;
		gauntlet$expectedLoaded = loaded;
		gauntlet$expectedFrontier = frontier;
		int size = expected.size();
		if (size == 0) {
			this.gauntlet$lastExpected = expected;
			this.gauntlet$lastExpectedSize = 0;
			this.gauntlet$lastExpectedClean = true;
			return;
		}
		ChunkLoadingRenderState loading = this.levelRenderState.chunkLoadingRenderState;
		LongOpenHashSet added = loading.addedLoadedChunks;
		boolean sameStorage = added == this.gauntlet$lastAddedA || added == this.gauntlet$lastAddedB;
		if (stable && this.gauntlet$lastExpectedClean
			&& expected == this.gauntlet$lastExpected
			&& size == this.gauntlet$lastExpectedSize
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
				this.gauntlet$lastExpectedClean = loading.loadedExpectedChunks.isEmpty();
				return;
			}
		}
		original.call(expected, action);
		this.gauntlet$lastExpected = expected;
		this.gauntlet$lastExpectedSize = size;
		if (!sameStorage) {
			if (this.gauntlet$lastAddedA == null) {
				this.gauntlet$lastAddedA = added;
			} else if (this.gauntlet$lastAddedB == null) {
				this.gauntlet$lastAddedB = added;
			} else {
				// Storage was replaced (e.g. updateViewRadius): reset both double-buffer slots.
				this.gauntlet$lastAddedA = added;
				this.gauntlet$lastAddedB = null;
			}
		}
		this.gauntlet$lastExpectedClean = loading.loadedExpectedChunks.isEmpty();
	}

	@Unique private static volatile boolean gauntlet$digestConfirmed;

	@Unique
	private static boolean gauntlet$digestActive() {
		// Both contributors must be applied: the digest mixin maintains the rolling hashes and
		// TerrainLevelRendererChunkBatchMixin resets them at every clearVisibleSections. Once
		// confirmed applied, avoid repeated map lookups while preserving failure checks.
		if (gauntlet$digestConfirmed) {
			return !MixinHealth.hasFailed("SectionOcclusionGraphDigestMixin");
		}
		boolean ready = MixinHealth.isApplied("SectionOcclusionGraphDigestMixin")
			&& MixinHealth.isApplied("TerrainLevelRendererChunkBatchMixin")
			&& !MixinHealth.hasFailed("SectionOcclusionGraphDigestMixin");
		if (ready) {
			gauntlet$digestConfirmed = true;
		}
		return ready;
	}

	@WrapOperation(
		method = "extract",
		at = @At(value = "NEW", target = "()Lnet/minecraft/client/renderer/chunk/RenderRegionCache;")
	)
	private RenderRegionCache gauntlet$checkCleanAndSkipCacheAlloc(
		Operation<RenderRegionCache> original,
		@Local(argsOnly = true) Camera camera
	) {
		if (camera != null) TerrainUploadQueue.updateCamera(camera);
		gauntlet$loaded = TerrainTopology.loadedChunksEpoch();
		gauntlet$frontier = gauntlet$frontierEpoch();
		long dEpoch = TerrainTopology.dirtySections();
		long vEpoch = TerrainTopology.visibleSections();
		ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleList = this.levelRenderer.visibleSections();
		int vSize = visibleList.size();
		this.gauntlet$dirtyEpochBefore = dEpoch;
		this.gauntlet$visEpochBefore = vEpoch;
		this.gauntlet$visSizeBefore = vSize;
		this.gauntlet$sawDirty = false;
		this.gauntlet$nonPlayerBudgetExhausted = false;
		// The cache and dirty scratch list are per-extract-call state; drop last call's references.
		this.gauntlet$realRegionCache = null;
		this.gauntlet$dirtyScratch.clear();
		this.gauntlet$useDirtyScratch = false;

		boolean digestActive = gauntlet$digestActive();
		boolean cleanList = digestActive
			? TerrainTopology.visibleSectionsDigest1 == this.gauntlet$lastCleanDigest1
				&& TerrainTopology.visibleSectionsDigest2 == this.gauntlet$lastCleanDigest2
				&& TerrainTopology.visibleSectionsDigestSize == this.gauntlet$lastCleanDigestSize
				&& TerrainTopology.visibleSectionsDigestSize == vSize
			: vEpoch == this.gauntlet$lastCleanVisEpoch && vSize == this.gauntlet$lastCleanVisSize;
		if (GauntletCommon.config().terrainFastFrustumAndGrid && this.sectionUpdateTracker != null) {
			if (this.sectionUpdateTracker == this.gauntlet$lastCleanTracker
				&& gauntlet$frontier >= 0 && gauntlet$frontier == gauntlet$lastFrontier
				&& gauntlet$loaded == gauntlet$lastLoaded
				&& dEpoch == this.gauntlet$lastCleanDirtyEpoch
				&& cleanList) {
				this.gauntlet$skipScan = true;
				this.gauntlet$streamingBudgetActive = false;
				this.gauntlet$frameBudget = null;
				return GAUNTLET$EMPTY_CACHE;
			}
			// Single-pass register-hoisted scan over visibleSections.elements(): collects only
			// dirty sections in exact visibleSections order. If empty, skips beginExtractFrame,
			// streaming budget setup, and vanilla's loop entirely; if non-empty, vanilla's loop
			// iterates only the dirty subset (eliminating the double-walk on dirty/border frames).
			if (this.sectionUpdateTracker instanceof SectionUpdateTrackerFrameCache fc
				&& fc.gauntlet$collectDirtyVisible(this.levelRenderer.viewArea(), visibleList.elements(),
					vSize, this.gauntlet$dirtyScratch)) {
				if (this.gauntlet$dirtyScratch.isEmpty()) {
					this.gauntlet$skipScan = true;
					this.gauntlet$streamingBudgetActive = false;
					this.gauntlet$frameBudget = null;
					if (gauntlet$epochsMatch() && TerrainTopology.dirtySections() == dEpoch) {
						gauntlet$lastLoaded = gauntlet$loaded;
						gauntlet$lastFrontier = gauntlet$frontier;
						this.gauntlet$lastCleanTracker = this.sectionUpdateTracker;
						this.gauntlet$lastCleanDirtyEpoch = dEpoch;
						this.gauntlet$lastCleanVisEpoch = vEpoch;
						this.gauntlet$lastCleanVisSize = vSize;
						this.gauntlet$lastCleanDigest1 = TerrainTopology.visibleSectionsDigest1;
						this.gauntlet$lastCleanDigest2 = TerrainTopology.visibleSectionsDigest2;
						this.gauntlet$lastCleanDigestSize = TerrainTopology.visibleSectionsDigestSize;
					} else {
						this.gauntlet$lastCleanTracker = null;
					}
					return GAUNTLET$EMPTY_CACHE;
				}
				this.gauntlet$useDirtyScratch = true;
			}
		}
		this.gauntlet$skipScan = false;
		if (this.sectionUpdateTracker instanceof SectionUpdateTrackerFrameCache frameCache) {
			frameCache.gauntlet$beginExtractFrame();
		}

		BlockPos camPos = camera != null ? camera.blockPosition() : BlockPos.ZERO;
		this.gauntlet$camSectionX = SectionPos.blockToSectionCoord(camPos.getX());
		this.gauntlet$camSectionY = SectionPos.blockToSectionCoord(camPos.getY());
		this.gauntlet$camSectionZ = SectionPos.blockToSectionCoord(camPos.getZ());
		this.gauntlet$fastFlightActive = false;
		if (camera != null) {
			var pos = camera.position();
			long nowNs = System.nanoTime();
			long prevNs = this.gauntlet$prevCamNs;
			if (prevNs != 0L) {
				long dtNs = nowNs - prevNs;
				if (dtNs > 100_000L && dtNs < 500_000_000L) {
					double vx = pos.x - this.gauntlet$prevCamX;
					double vy = pos.y - this.gauntlet$prevCamY;
					double vz = pos.z - this.gauntlet$prevCamZ;
					double distSq = vx * vx + vy * vy + vz * vz;
					double minDist = GAUNTLET$FAST_FLIGHT_SPEED_BPS * (dtNs * 1.0e-9);
					if (distSq > minDist * minDist && distSq < 10_000.0) {
						double invDist = 1.0 / Math.sqrt(distSq);
						this.gauntlet$flightDirX = vx * invDist;
						this.gauntlet$flightDirY = vy * invDist;
						this.gauntlet$flightDirZ = vz * invDist;
						this.gauntlet$fastFlightActive = true;
					}
				}
			}
			this.gauntlet$prevCamX = pos.x;
			this.gauntlet$prevCamY = pos.y;
			this.gauntlet$prevCamZ = pos.z;
			this.gauntlet$prevCamNs = nowNs;
		}

		if (GauntletPacerRuntime.beginFrameStreamingBudget()) {
			FrameBudgetPacer pacer = GauntletPacerRuntime.budget();
			this.gauntlet$frameBudget = pacer;
			this.gauntlet$streamingBudgetActive = true;
			this.gauntlet$reserveVulkanUploadSlice = VulkanMeshTerrainEngine.get().isAvailable();
			int cappedFps = pacer.effectiveTargetFps();
			this.gauntlet$nearPriorityFloor = pacer.sharingOptionalWork() && GauntletPacerRuntime.frameHadGameTick()
				? 1 : cappedFps > 0 ? GAUNTLET$NEAR_FLOOR_CAPPED : GAUNTLET$NEAR_FLOOR_UNCAPPED;
		} else {
			this.gauntlet$frameBudget = null;
			this.gauntlet$streamingBudgetActive = false;
			this.gauntlet$reserveVulkanUploadSlice = false;
			this.gauntlet$nearPriorityFloor = GAUNTLET$NEAR_FLOOR_UNCAPPED;
		}
		// No cache allocation here: it happens lazily on the first dirty section's createRegion.
		return GAUNTLET$EMPTY_CACHE;
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	@WrapOperation(
		method = "extract",
		at = @At(
			value = "INVOKE",
			target = "Lit/unimi/dsi/fastutil/objects/ObjectArrayList;iterator()Lit/unimi/dsi/fastutil/objects/ObjectListIterator;"
		)
	)
	private ObjectListIterator gauntlet$skipCleanVisibleWalk(ObjectArrayList list, Operation<ObjectListIterator> original) {
		if (this.gauntlet$skipScan) {
			return ObjectIterators.EMPTY_ITERATOR;
		}
		if (this.gauntlet$useDirtyScratch && list == this.levelRenderer.visibleSections()) {
			return this.gauntlet$dirtyScratch.iterator();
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
	private RenderSectionRegion gauntlet$trackRegionSnapshot(
		RenderRegionCache cache,
		ClientLevel level,
		long sectionNode,
		Operation<RenderSectionRegion> original
	) {
		if (cache == GAUNTLET$EMPTY_CACHE) {
			// First dirty section this frame: allocate the real cache now (clean frames never do).
			cache = this.gauntlet$realRegionCache;
			if (cache == null) {
				cache = gauntlet$pooled;
				if (cache == null) cache = new RenderRegionCache();
				if ((Object) cache instanceof RegionSnapshotCache snapshots) {
					gauntlet$pooled = cache;
					snapshots.gauntlet$clearCopies();
				}
				this.gauntlet$realRegionCache = cache;
			}
		}
		if (!this.gauntlet$streamingBudgetActive) {
			return original.call(cache, level, sectionNode);
		}
		long t0 = System.nanoTime();
		RenderSectionRegion region = original.call(cache, level, sectionNode);
		FrameBudgetPacer pacer = this.gauntlet$frameBudget;
		(pacer != null ? pacer : GauntletPacerRuntime.budget()).recordStreamingWork(t0, System.nanoTime());
		return region;
	}

	@ModifyExpressionValue(
		method = "extract",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/SectionUpdateTracker$SectionDirtyState;isDirty()Z")
	)
	private boolean gauntlet$budgetNonPlayerSectionSnapshots(
		boolean dirty,
		@Local SectionRenderDispatcher.RenderSection section,
		@Local SectionUpdateTracker.SectionDirtyState state
	) {
		if (!dirty) {
			return false;
		}
		if (section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED && sectionUpdateTracker != null
			&& !sectionUpdateTracker.hasAllNeighbors(level, section.getSectionNode())) return false;
		this.gauntlet$sawDirty = true;
		if (!this.gauntlet$streamingBudgetActive || state.isDirtyFromPlayer()) {
			return true;
		}
		FrameBudgetPacer pacer = this.gauntlet$frameBudget;
		if (pacer == null) {
			pacer = this.gauntlet$frameBudget = GauntletPacerRuntime.budget();
		}
		if (this.gauntlet$nonPlayerBudgetExhausted || pacer.drainingStaging()) {
			pacer.recordSnapshotThrottled();
			return false;
		}
		if (pacer.hasSnapshotStreamingHeadroom(this.gauntlet$reserveVulkanUploadSlice)) {
			return true;
		}
		long node = section.getSectionNode();
		int dx = SectionPos.x(node) - this.gauntlet$camSectionX;
		int dy = SectionPos.y(node) - this.gauntlet$camSectionY;
		int dz = SectionPos.z(node) - this.gauntlet$camSectionZ;
		boolean nearby = Math.abs(dx) <= GAUNTLET$NEAR_SECTION_RADIUS
			&& Math.abs(dy) <= GAUNTLET$NEAR_SECTION_RADIUS
			&& Math.abs(dz) <= GAUNTLET$NEAR_SECTION_RADIUS;
		if (!nearby && this.gauntlet$fastFlightActive
			&& Math.abs(dx) <= GAUNTLET$FLIGHT_CONE_RADIUS
			&& Math.abs(dy) <= GAUNTLET$FLIGHT_CONE_RADIUS
			&& Math.abs(dz) <= GAUNTLET$FLIGHT_CONE_RADIUS) {
			double dot = dx * this.gauntlet$flightDirX + dy * this.gauntlet$flightDirY + dz * this.gauntlet$flightDirZ;
			if (dot > 0.0) {
				double distSq = (double) dx * dx + (double) dy * dy + (double) dz * dz;
				nearby = dot * dot > (GAUNTLET$FLIGHT_CONE_COS * GAUNTLET$FLIGHT_CONE_COS) * distSq;
			}
		}
		int floor = nearby ? this.gauntlet$nearPriorityFloor : 1;
		boolean allowed = pacer.allowSnapshotStreamingWork(floor, this.gauntlet$reserveVulkanUploadSlice);
		if (!allowed && pacer.isSnapshotBudgetExhausted(this.gauntlet$nearPriorityFloor, this.gauntlet$reserveVulkanUploadSlice)) {
			this.gauntlet$nonPlayerBudgetExhausted = true;
		}
		return allowed;
	}

	@Inject(
		method = "extract",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extractVisibleEntities(Lnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/culling/Frustum;Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/renderer/state/level/LevelRenderState;)V")
	)
	private void gauntlet$recordCleanScan(CallbackInfo ci) {
		if ((Object) gauntlet$realRegionCache instanceof RegionSnapshotCache snapshots) snapshots.gauntlet$clearCopies();
		this.gauntlet$realRegionCache = null;
		this.gauntlet$dirtyScratch.clear();
		this.gauntlet$useDirtyScratch = false;
		if (this.sectionUpdateTracker instanceof SectionUpdateTrackerFrameCache frameCache) {
			frameCache.gauntlet$endExtractFrame();
		}
		if (this.gauntlet$skipScan) {
			return;
		}
		if (!this.gauntlet$sawDirty && gauntlet$epochsMatch() && TerrainTopology.dirtySections() == this.gauntlet$dirtyEpochBefore) {
			gauntlet$lastLoaded = gauntlet$loaded;
			gauntlet$lastFrontier = gauntlet$frontier;
			this.gauntlet$lastCleanTracker = this.sectionUpdateTracker;
			this.gauntlet$lastCleanDirtyEpoch = this.gauntlet$dirtyEpochBefore;
			this.gauntlet$lastCleanVisEpoch = this.gauntlet$visEpochBefore;
			this.gauntlet$lastCleanVisSize = this.gauntlet$visSizeBefore;
			this.gauntlet$lastCleanDigest1 = TerrainTopology.visibleSectionsDigest1;
			this.gauntlet$lastCleanDigest2 = TerrainTopology.visibleSectionsDigest2;
			this.gauntlet$lastCleanDigestSize = TerrainTopology.visibleSectionsDigestSize;
		} else {
			this.gauntlet$lastCleanTracker = null;
		}
	}
}
