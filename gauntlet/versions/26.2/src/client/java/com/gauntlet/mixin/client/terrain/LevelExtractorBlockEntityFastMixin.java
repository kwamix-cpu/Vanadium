package com.gauntlet.mixin.client.terrain;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.culling.RenderStatePool;
import com.gauntlet.core.diagnostics.MixinHealth;
import com.gauntlet.render.culling.DormantBlockEntityFilter;
import com.gauntlet.render.instancing.StillModels;
import com.gauntlet.render.terrain.SectionMeshSwapHook;
import com.gauntlet.render.terrain.TerrainTopology;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;

/**
 * Eliminates per-frame {@code PoseStack} / {@code ObjectListIterator} allocations and 2,000–8,000
 * {@code RenderSection} cache misses in {@link LevelExtractor#extractVisibleBlockEntities} by
 * caching the compact subset of visible sections that carry renderable block entities, validated
 * against pre-scan {@link TerrainTopology#blockEntityMeshes()}, visible-section epoch/digest, and
 * O(k) live section-identity checks.
 */
@Mixin(LevelExtractor.class)
public abstract class LevelExtractorBlockEntityFastMixin {
	@Shadow @Final private LevelRenderer levelRenderer;
	@Shadow private ClientLevel level;

	@Unique private static final boolean GAUNTLET$SWAP_HOOK =
		SectionMeshSwapHook.class.isAssignableFrom(SectionRenderDispatcher.RenderSection.class);

	@Unique private final PoseStack gauntlet$crumblingPoseStack = new PoseStack();
	@Unique private long gauntlet$lastKnownNowMs;
	@Unique private long gauntlet$lastSyncNanos;

	@Unique private SectionRenderDispatcher.RenderSection[] gauntlet$beSections = new SectionRenderDispatcher.RenderSection[32];
	@Unique private int[] gauntlet$beIndices = new int[32];
	@Unique private int gauntlet$beCount;
	@Unique private boolean gauntlet$beCacheValid;
	@Unique private ClientLevel gauntlet$lastLevel;
	@Unique private Object gauntlet$lastVisList;
	@Unique private int gauntlet$lastVisSize = -1;
	@Unique private long gauntlet$lastVisEpoch = Long.MIN_VALUE;
	@Unique private long gauntlet$lastBeEpoch = Long.MIN_VALUE;
	@Unique private long gauntlet$lastDigest1;
	@Unique private long gauntlet$lastDigest2;

	@Inject(method = {"setLevel", "allChanged"}, at = @At("HEAD"))
	private void gauntlet$invalidateBeCacheOnReset(CallbackInfo ci) {
		DormantBlockEntityFilter.invalidate();
		StillModels.invalidate();
		gauntlet$clearBeCache();
	}

	@Unique
	private void gauntlet$clearBeCache() {
		if (gauntlet$beCount > 0) {
			Arrays.fill(gauntlet$beSections, 0, gauntlet$beCount, null);
			gauntlet$beCount = 0;
		}
		gauntlet$beCacheValid = false;
		gauntlet$lastLevel = null;
		gauntlet$lastVisList = null;
		gauntlet$lastVisSize = -1;
	}

	@Unique private static boolean gauntlet$healthResolved;
	@Unique private static boolean gauntlet$canCacheSections;
	@Unique private static boolean gauntlet$digestApplied;

	@Unique
	private static void gauntlet$resolveHealth() {
		gauntlet$canCacheSections = GAUNTLET$SWAP_HOOK && MixinHealth.isApplied("TerrainLevelRendererChunkBatchMixin");
		gauntlet$digestApplied = MixinHealth.isApplied("SectionOcclusionGraphDigestMixin");
		gauntlet$healthResolved = true;
	}

	@Unique
	private static boolean gauntlet$canCacheBeSections() {
		if (!gauntlet$healthResolved) {
			gauntlet$resolveHealth();
		}
		return gauntlet$canCacheSections;
	}

	@Unique
	private static boolean gauntlet$digestActive() {
		if (!gauntlet$healthResolved) {
			gauntlet$resolveHealth();
		}
		return gauntlet$digestApplied && !MixinHealth.hasFailed("SectionOcclusionGraphDigestMixin");
	}

	@WrapMethod(method = "extractVisibleBlockEntities")
	private void gauntlet$extractVisibleBlockEntities(
		Camera camera,
		float partialTick,
		LevelRenderState levelRenderState,
		Operation<Void> original
	) {
		StillModels.Frame still = StillModels.frame(levelRenderState);
		if (!GauntletCommon.config().terrainFastFrustumAndGrid) {
			still.clear();
			gauntlet$clearBeCache();
			original.call(camera, partialTick, levelRenderState);
			return;
		}
		// This replacement skips the vanilla body's HEAD/RETURN injections.
		still.begin(camera.position(), partialTick, this.level.getGameTime());
		RenderStatePool.beginBlockEntityExtract();
		try {
			gauntlet$extractPooledBlockEntities(camera, partialTick, levelRenderState);
		} finally {
			RenderStatePool.endBlockEntityExtract();
		}
	}

	@Unique
	private void gauntlet$extractPooledBlockEntities(Camera camera, float partialTick, LevelRenderState levelRenderState) {
		Vec3 camPos = camera.position();
		double camX = camPos.x();
		double camY = camPos.y();
		double camZ = camPos.z();
		ObjectArrayList<SectionRenderDispatcher.RenderSection> visible = this.levelRenderer.visibleSections();
		Object[] elements = visible.elements();
		int size = visible.size();
		boolean useHook = GAUNTLET$SWAP_HOOK;
		BlockEntityRenderDispatcher dispatcher = this.levelRenderer.blockEntityRenderDispatcher();
		List<BlockEntityRenderState> outStates = levelRenderState.blockEntityRenderStates;
		Long2ObjectMap<SortedSet<BlockDestructionProgress>> destruction = this.level.destructionProgress();
		boolean hasDestruction = !destruction.isEmpty();
		long now = 0L;

		if (gauntlet$canCacheBeSections()) {
			// Read in-flight counter BEFORE epoch so any publish completed prior to inFlight == 0
			// is guaranteed to be visible in beEpochBefore; an active publish falls back to a live scan.
			int inFlightBefore = TerrainTopology.blockEntityPublishInFlight();
			long beEpochBefore = TerrainTopology.blockEntityMeshes();
			if (inFlightBefore != 0) {
				gauntlet$clearBeCache();
				for (int i = 0; i < size; i++) {
					SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection) elements[i];
					now = gauntlet$extractSectionBlockEntities(
						section, true, now, camX, camY, camZ, partialTick,
						dispatcher, levelRenderState, destruction, hasDestruction
					);
				}
			} else {
				long visEpoch = TerrainTopology.visibleSections();
				boolean digestActive = gauntlet$digestActive();
				long d1 = TerrainTopology.visibleSectionsDigest1;
				long d2 = TerrainTopology.visibleSectionsDigest2;
				int dSize = TerrainTopology.visibleSectionsDigestSize;

				boolean listKeyMatch = digestActive
					? (dSize == size && d1 == gauntlet$lastDigest1 && d2 == gauntlet$lastDigest2)
					: (visEpoch == gauntlet$lastVisEpoch);
				boolean hit = gauntlet$beCacheValid
					&& this.level == gauntlet$lastLevel
					&& visible == gauntlet$lastVisList
					&& size == gauntlet$lastVisSize
					&& beEpochBefore == gauntlet$lastBeEpoch
					&& listKeyMatch;
				boolean useCached = false;
				boolean liveFallback = false;
				if (hit) {
					SectionRenderDispatcher.RenderSection[] cached = gauntlet$beSections;
					int[] indices = gauntlet$beIndices;
					int cnt = gauntlet$beCount;
					for (int k = 0; k < cnt; k++) {
						int idx = indices[k];
						if (idx >= size || elements[idx] != cached[k]) {
							hit = false;
							break;
						}
					}
					if (hit) {
						if (TerrainTopology.blockEntityPublishInFlight() == 0
								&& TerrainTopology.blockEntityMeshes() == beEpochBefore) {
							useCached = true;
						} else {
							gauntlet$clearBeCache();
							liveFallback = true;
						}
					}
				}
				if (!hit && !liveFallback) {
					int prevCount = gauntlet$beCount;
					int nextCount = 0;
					SectionRenderDispatcher.RenderSection[] cached = gauntlet$beSections;
					int[] indices = gauntlet$beIndices;
					for (int i = 0; i < size; i++) {
						SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection) elements[i];
						if (((SectionMeshSwapHook) section).gauntlet$hasBlockEntities()) {
							if (nextCount == cached.length) {
								int newCap = cached.length << 1;
								cached = Arrays.copyOf(cached, newCap);
								indices = Arrays.copyOf(indices, newCap);
								gauntlet$beSections = cached;
								gauntlet$beIndices = indices;
							}
							cached[nextCount] = section;
							indices[nextCount] = i;
							nextCount++;
						}
					}
					if (nextCount < prevCount) {
						Arrays.fill(cached, nextCount, prevCount, null);
					}
					gauntlet$beCount = nextCount;
					boolean cleanScan = TerrainTopology.blockEntityPublishInFlight() == 0
						&& TerrainTopology.blockEntityMeshes() == beEpochBefore;
					if (cleanScan) {
						gauntlet$lastLevel = this.level;
						gauntlet$lastVisList = visible;
						gauntlet$lastVisSize = size;
						gauntlet$lastVisEpoch = visEpoch;
						gauntlet$lastBeEpoch = beEpochBefore;
						gauntlet$lastDigest1 = d1;
						gauntlet$lastDigest2 = d2;
						gauntlet$beCacheValid = true;
						useCached = true;
					} else {
						gauntlet$clearBeCache();
					}
				}
				if (useCached) {
					SectionRenderDispatcher.RenderSection[] cached = gauntlet$beSections;
					int cnt = gauntlet$beCount;
					for (int k = 0; k < cnt; k++) {
						now = gauntlet$extractSectionBlockEntities(
							cached[k], true, now, camX, camY, camZ, partialTick,
							dispatcher, levelRenderState, destruction, hasDestruction
						);
					}
				} else {
					for (int i = 0; i < size; i++) {
						SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection) elements[i];
						now = gauntlet$extractSectionBlockEntities(
							section, true, now, camX, camY, camZ, partialTick,
							dispatcher, levelRenderState, destruction, hasDestruction
						);
					}
				}
			}
		} else {
			gauntlet$clearBeCache();
			for (int i = 0; i < size; i++) {
				SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection) elements[i];
				now = gauntlet$extractSectionBlockEntities(
					section, useHook, now, camX, camY, camZ, partialTick,
					dispatcher, levelRenderState, destruction, hasDestruction
				);
			}
		}

		Set<BlockEntity> globalEntities = this.level.getGloballyRenderedBlockEntities();
		if (!globalEntities.isEmpty()) {
			Iterator<BlockEntity> it = globalEntities.iterator();
			while (it.hasNext()) {
				BlockEntity be = it.next();
				if (be.isRemoved()) {
					it.remove();
				} else {
					BlockEntityRenderState state = dispatcher.tryExtractRenderState(be, partialTick, null, true);
					if (state != null) {
						outStates.add(state);
					}
				}
			}
		}
	}

	@Unique
	private long gauntlet$extractSectionBlockEntities(
		SectionRenderDispatcher.RenderSection section,
		boolean useHook,
		long now,
		double camX,
		double camY,
		double camZ,
		float partialTick,
		BlockEntityRenderDispatcher dispatcher,
		LevelRenderState levelRenderState,
		Long2ObjectMap<SortedSet<BlockDestructionProgress>> destruction,
		boolean hasDestruction
	) {
		List<BlockEntity> blockEntities = section.getSectionMesh().getRenderableBlockEntities();
		int beCount = blockEntities.size();
		if (beCount == 0) {
			return now;
		}
		if (useHook) {
			long fadeEnd = ((SectionMeshSwapHook) section).gauntlet$fadeEndMs();
			if (fadeEnd > this.gauntlet$lastKnownNowMs) {
				if (now == 0L) {
					long nanoNow = System.nanoTime();
					if (this.gauntlet$lastSyncNanos == 0L || (nanoNow - this.gauntlet$lastSyncNanos) >= 1_000_000L) {
						this.gauntlet$lastKnownNowMs = Util.getMillis();
						this.gauntlet$lastSyncNanos = nanoNow;
					}
					now = this.gauntlet$lastKnownNowMs;
				}
				if (now < fadeEnd && section.getVisibility(now) < 0.3f) {
					return now;
				}
			}
		} else {
			if (now == 0L) {
				long nanoNow = System.nanoTime();
				if (this.gauntlet$lastSyncNanos == 0L || (nanoNow - this.gauntlet$lastSyncNanos) >= 1_000_000L) {
					this.gauntlet$lastKnownNowMs = Util.getMillis();
					this.gauntlet$lastSyncNanos = nanoNow;
				}
				now = this.gauntlet$lastKnownNowMs;
			}
			if (section.getVisibility(now) < 0.3f) {
				return now;
			}
		}
		List<BlockEntityRenderState> outStates = levelRenderState.blockEntityRenderStates;
		StillModels.Frame still = StillModels.frame(levelRenderState);
		for (int j = 0; j < beCount; j++) {
			BlockEntity blockEntity = blockEntities.get(j);
			if (!(hasDestruction && destruction.containsKey(blockEntity.getBlockPos().asLong())) && still.takes(blockEntity)
					|| DormantBlockEntityFilter.isDormantVanillaBrushable(blockEntity, dispatcher)) {
				continue;
			}
			ModelFeatureRenderer.CrumblingOverlay overlay = null;
			if (hasDestruction) {
				BlockPos pos = blockEntity.getBlockPos();
				SortedSet<BlockDestructionProgress> progressSet = destruction.get(pos.asLong());
				if (progressSet != null && !progressSet.isEmpty()) {
					PoseStack ps = this.gauntlet$crumblingPoseStack;
					ps.pushPose();
					ps.translate((double) pos.getX() - camX, (double) pos.getY() - camY, (double) pos.getZ() - camZ);
					overlay = new ModelFeatureRenderer.CrumblingOverlay(progressSet.last().getProgress(), ps.last().copy());
					ps.popPose();
				}
			}
			BlockEntityRenderState state = dispatcher.tryExtractRenderState(blockEntity, partialTick, overlay, false);
			if (state != null && !still.keep(blockEntity, state, dispatcher, levelRenderState.cameraRenderState)) {
				outStates.add(state);
			}
		}
		return now;
	}
}
