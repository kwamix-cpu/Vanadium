package com.vanadium.mixin.client.terrain;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.culling.RenderStatePool;
import com.vanadium.core.diagnostics.MixinHealth;
import com.vanadium.core.visuals.ChunkFadeMath;
import com.vanadium.render.culling.DormantBlockEntityFilter;
import com.vanadium.render.instancing.StillModels;
import com.vanadium.render.terrain.SectionMeshSwapHook;
import com.vanadium.render.terrain.TerrainTopology;
import com.vanadium.visuals.VisualsRuntime;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.SortedSet;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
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

/**
 * Eliminates per-frame {@code PoseStack} / {@code ObjectListIterator} allocations and thousands of
 * {@code RenderSection} cache misses in 26.3 {@link LevelExtractor#extractVisibleBlockEntities} by
 * caching the compact subset of visible sections that carry renderable block entities, validated
 * against pre-scan {@link TerrainTopology#blockEntityMeshes()}, visible-section epoch/digest, and
 * O(k) live section-identity checks.
 */
@Mixin(LevelExtractor.class)
public abstract class LevelExtractorBlockEntityFastMixin {
	@Shadow @Final private Minecraft minecraft;
	@Shadow @Final private LevelRenderer levelRenderer;
	@Shadow private ClientLevel level;

	@Unique private static final boolean VANADIUM$SWAP_HOOK =
		SectionMeshSwapHook.class.isAssignableFrom(SectionRenderDispatcher.RenderSection.class);

	@Unique private final PoseStack vanadium$crumblingPoseStack = new PoseStack();
	@Unique private long vanadium$lastKnownNowMs;
	@Unique private long vanadium$lastSyncNanos;

	@Unique private SectionRenderDispatcher.RenderSection[] vanadium$beSections = new SectionRenderDispatcher.RenderSection[32];
	@Unique private int[] vanadium$beIndices = new int[32];
	@Unique private int vanadium$beCount;
	@Unique private boolean vanadium$beCacheValid;
	@Unique private ClientLevel vanadium$lastLevel;
	@Unique private Object vanadium$lastVisList;
	@Unique private int vanadium$lastVisSize = -1;
	@Unique private long vanadium$lastVisEpoch = Long.MIN_VALUE;
	@Unique private long vanadium$lastBeEpoch = Long.MIN_VALUE;
	@Unique private long vanadium$lastDigest1;
	@Unique private long vanadium$lastDigest2;

	@Inject(method = {"setLevel", "allChanged"}, at = @At("HEAD"))
	private void vanadium$invalidateBeCacheOnReset(CallbackInfo ci) {
		DormantBlockEntityFilter.invalidate();
		StillModels.invalidate();
		vanadium$clearBeCache();
	}

	@Unique
	private void vanadium$clearBeCache() {
		if (vanadium$beCount > 0) {
			Arrays.fill(vanadium$beSections, 0, vanadium$beCount, null);
			vanadium$beCount = 0;
		}
		vanadium$beCacheValid = false;
		vanadium$lastLevel = null;
		vanadium$lastVisList = null;
		vanadium$lastVisSize = -1;
	}

	@Unique private static boolean vanadium$healthResolved;
	@Unique private static boolean vanadium$canCacheSections;
	@Unique private static boolean vanadium$digestApplied;

	@Unique
	private static void vanadium$resolveHealth() {
		vanadium$canCacheSections = VANADIUM$SWAP_HOOK && MixinHealth.isApplied("TerrainLevelRendererChunkBatchMixin");
		vanadium$digestApplied = MixinHealth.isApplied("SectionOcclusionGraphDigestMixin");
		vanadium$healthResolved = true;
	}

	@Unique
	private static boolean vanadium$canCacheBeSections() {
		if (!vanadium$healthResolved) {
			vanadium$resolveHealth();
		}
		return vanadium$canCacheSections;
	}

	@Unique
	private static boolean vanadium$digestActive() {
		if (!vanadium$healthResolved) {
			vanadium$resolveHealth();
		}
		return vanadium$digestApplied && !MixinHealth.hasFailed("SectionOcclusionGraphDigestMixin");
	}

	@WrapMethod(method = "extractVisibleBlockEntities")
	private void vanadium$extractVisibleBlockEntities(
		Camera camera,
		float partialTick,
		LevelRenderState levelRenderState,
		Operation<Void> original
	) {
		StillModels.Frame still = StillModels.frame(levelRenderState);
		if (!VanadiumCommon.config().terrainFastFrustumAndGrid) {
			still.clear();
			vanadium$clearBeCache();
			original.call(camera, partialTick, levelRenderState);
			return;
		}
		// This replacement skips the vanilla body's HEAD/RETURN injections.
		still.begin(camera.position(), partialTick, this.level.getGameTime());
		RenderStatePool.beginBlockEntityExtract();
		try {
			vanadium$extractPooledBlockEntities(camera, partialTick, levelRenderState);
		} finally {
			RenderStatePool.endBlockEntityExtract();
		}
	}

	@Unique
	private void vanadium$extractPooledBlockEntities(Camera camera, float partialTick, LevelRenderState levelRenderState) {
		Vec3 camPos = camera.position();
		double camX = camPos.x();
		double camY = camPos.y();
		double camZ = camPos.z();
		ObjectArrayList<SectionRenderDispatcher.RenderSection> visible = this.levelRenderer.visibleSections();
		Object[] elements = visible.elements();
		int size = visible.size();
		boolean useHook = VANADIUM$SWAP_HOOK;
		BlockEntityRenderDispatcher dispatcher = this.levelRenderer.blockEntityRenderDispatcher();
		List<BlockEntityRenderState> outStates = levelRenderState.blockEntityRenderStates;
		Long2ObjectMap<SortedSet<BlockDestructionProgress>> destruction = this.level.destructionProgress();
		boolean hasDestruction = !destruction.isEmpty();
		long vanillaFadeMs = Util.toMillis(this.minecraft.options.chunkSectionFadeInTime().get());
		boolean smoothFade = VisualsRuntime.smoothChunkFade();
		long effectiveFadeMs = vanillaFadeMs;
		if (effectiveFadeMs > 0L && smoothFade) {
			long configured = ChunkFadeMath.fadeDurationMs(VisualsRuntime.cfg().visualChunkFadeDurationSeconds);
			if (configured > 0L) {
				effectiveFadeMs = configured;
			}
		}
		long now = 0L;

		if (vanadium$canCacheBeSections()) {
			// Read in-flight counter BEFORE epoch so any publish completed prior to inFlight == 0
			// is guaranteed to be visible in beEpochBefore; an active publish falls back to a live scan.
			int inFlightBefore = TerrainTopology.blockEntityPublishInFlight();
			long beEpochBefore = TerrainTopology.blockEntityMeshes();
			if (inFlightBefore != 0) {
				vanadium$clearBeCache();
				for (int i = 0; i < size; i++) {
					SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection) elements[i];
					now = vanadium$extractSectionBlockEntities(
						section, true, now, vanillaFadeMs, effectiveFadeMs, smoothFade,
						camX, camY, camZ, partialTick, dispatcher, levelRenderState, destruction, hasDestruction
					);
				}
			} else {
				long visEpoch = TerrainTopology.visibleSections();
				boolean digestActive = vanadium$digestActive();
				long d1 = TerrainTopology.visibleSectionsDigest1;
				long d2 = TerrainTopology.visibleSectionsDigest2;
				int dSize = TerrainTopology.visibleSectionsDigestSize;

				boolean listKeyMatch = digestActive
					? (dSize == size && d1 == vanadium$lastDigest1 && d2 == vanadium$lastDigest2)
					: (visEpoch == vanadium$lastVisEpoch);
				boolean hit = vanadium$beCacheValid
					&& this.level == vanadium$lastLevel
					&& visible == vanadium$lastVisList
					&& size == vanadium$lastVisSize
					&& beEpochBefore == vanadium$lastBeEpoch
					&& listKeyMatch;
				boolean useCached = false;
				boolean liveFallback = false;
				if (hit) {
					SectionRenderDispatcher.RenderSection[] cached = vanadium$beSections;
					int[] indices = vanadium$beIndices;
					int cnt = vanadium$beCount;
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
							vanadium$clearBeCache();
							liveFallback = true;
						}
					}
				}
				if (!hit && !liveFallback) {
					int prevCount = vanadium$beCount;
					int nextCount = 0;
					SectionRenderDispatcher.RenderSection[] cached = vanadium$beSections;
					int[] indices = vanadium$beIndices;
					for (int i = 0; i < size; i++) {
						SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection) elements[i];
						if (((SectionMeshSwapHook) section).vanadium$hasBlockEntities()) {
							if (nextCount == cached.length) {
								int newCap = cached.length << 1;
								cached = Arrays.copyOf(cached, newCap);
								indices = Arrays.copyOf(indices, newCap);
								vanadium$beSections = cached;
								vanadium$beIndices = indices;
							}
							cached[nextCount] = section;
							indices[nextCount] = i;
							nextCount++;
						}
					}
					if (nextCount < prevCount) {
						Arrays.fill(cached, nextCount, prevCount, null);
					}
					vanadium$beCount = nextCount;
					boolean cleanScan = TerrainTopology.blockEntityPublishInFlight() == 0
						&& TerrainTopology.blockEntityMeshes() == beEpochBefore;
					if (cleanScan) {
						vanadium$lastLevel = this.level;
						vanadium$lastVisList = visible;
						vanadium$lastVisSize = size;
						vanadium$lastVisEpoch = visEpoch;
						vanadium$lastBeEpoch = beEpochBefore;
						vanadium$lastDigest1 = d1;
						vanadium$lastDigest2 = d2;
						vanadium$beCacheValid = true;
						useCached = true;
					} else {
						vanadium$clearBeCache();
					}
				}
				if (useCached) {
					SectionRenderDispatcher.RenderSection[] cached = vanadium$beSections;
					int cnt = vanadium$beCount;
					for (int k = 0; k < cnt; k++) {
						now = vanadium$extractSectionBlockEntities(
							cached[k], true, now, vanillaFadeMs, effectiveFadeMs, smoothFade,
							camX, camY, camZ, partialTick, dispatcher, levelRenderState, destruction, hasDestruction
						);
					}
				} else {
					for (int i = 0; i < size; i++) {
						SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection) elements[i];
						now = vanadium$extractSectionBlockEntities(
							section, true, now, vanillaFadeMs, effectiveFadeMs, smoothFade,
							camX, camY, camZ, partialTick, dispatcher, levelRenderState, destruction, hasDestruction
						);
					}
				}
			}
		} else {
			vanadium$clearBeCache();
			for (int i = 0; i < size; i++) {
				SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection) elements[i];
				now = vanadium$extractSectionBlockEntities(
					section, useHook, now, vanillaFadeMs, effectiveFadeMs, smoothFade,
					camX, camY, camZ, partialTick, dispatcher, levelRenderState, destruction, hasDestruction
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
	private long vanadium$extractSectionBlockEntities(
		SectionRenderDispatcher.RenderSection section,
		boolean useHook,
		long now,
		long vanillaFadeMs,
		long effectiveFadeMs,
		boolean smoothFade,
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
		if (effectiveFadeMs > 0L) {
			if (now == 0L) {
				long nanoNow = System.nanoTime();
				if (this.vanadium$lastSyncNanos == 0L || (nanoNow - this.vanadium$lastSyncNanos) >= 1_000_000L) {
					this.vanadium$lastKnownNowMs = Util.getMillis();
					this.vanadium$lastSyncNanos = nanoNow;
				}
				now = this.vanadium$lastKnownNowMs;
			}
			if (useHook) {
				if (((SectionMeshSwapHook) section).vanadium$visibility(now, effectiveFadeMs, smoothFade) < 0.3f) {
					return now;
				}
			} else if (section.getVisibility(now, vanillaFadeMs) < 0.3f) {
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
					PoseStack ps = this.vanadium$crumblingPoseStack;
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
