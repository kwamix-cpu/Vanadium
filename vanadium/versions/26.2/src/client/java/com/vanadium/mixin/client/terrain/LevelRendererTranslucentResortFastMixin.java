package com.vanadium.mixin.client.terrain;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.diagnostics.MixinHealth;
import com.vanadium.render.terrain.SectionMeshRenderCache;
import com.vanadium.render.terrain.SectionMeshSwapHook;
import com.vanadium.render.terrain.TerrainTopology;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Eliminates per-frame {@link BlockPos}, {@link TranslucencyPointOfView}, and
 * {@code ObjectListIterator} allocations in {@link LevelRenderer#scheduleTranslucentSectionResort},
 * rejects non-translucent sections before reading {@code AtomicReference<SectionMesh>} or computing
 * {@code TranslucencyPointOfView}, and skips redundant sweeps in O(1) once all visible sections
 * have been checked for the current camera block position and terrain topology.
 */
@Mixin(value = LevelRenderer.class, priority = 500)
public abstract class LevelRendererTranslucentResortFastMixin {
	// NOTE: Do NOT reference ChunkSectionLayer in a static field initializer on LevelRenderer!
	// On MC 26.3, RenderPipelines.<clinit> loads LevelRenderer before SOLID_TERRAIN /
	// CUTOUT_TERRAIN / TRANSLUCENT_TERRAIN are assigned; touching ChunkSectionLayer here would
	// trigger ChunkSectionLayer.<clinit> prematurely and leave its RenderPipeline fields null.
	@Unique private static final boolean VANADIUM$SWAP_HOOK =
		SectionMeshSwapHook.class.isAssignableFrom(SectionRenderDispatcher.RenderSection.class);

	@Shadow @Final private ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections;
	@Shadow @Final private ObjectArrayList<SectionRenderDispatcher.RenderSection> nearbyVisibleSections;
	@Shadow private BlockPos lastTranslucentSortBlockPos;
	@Shadow private int translucencyResortIterationIndex;

	@Shadow
	private void scheduleResort(
		SectionRenderDispatcher.RenderSection section,
		TranslucencyPointOfView pov,
		Vec3 cameraPos,
		boolean changedBlockPos,
		boolean nearby
	) {
		throw new AssertionError();
	}

	@Unique private final TranslucencyPointOfView vanadium$pov = new TranslucencyPointOfView();
	@Unique private final BlockPos.MutableBlockPos vanadium$lastSortPos = new BlockPos.MutableBlockPos();
	@Unique private long vanadium$lastResortTopology = Long.MIN_VALUE;
	@Unique private long vanadium$lastResortVisGen = Long.MIN_VALUE;
	@Unique private int vanadium$sweptCount;
	@Unique private boolean vanadium$resortSwept;
	// Content fingerprint of the list at the start of the current sweep cycle: rotation-only
	// frames refill visibleSections with identical content but bump the epoch, which would
	// otherwise reset the round-robin sweep every frame and never let it reach steady state.
	@Unique private long vanadium$lastSweptDigest1;
	@Unique private long vanadium$lastSweptDigest2;
	@Unique private int vanadium$lastSweptDigestSize = -1;

	@Unique private static boolean vanadium$digestHealthResolved;
	@Unique private static boolean vanadium$digestHealthActive;

	@Unique
	private static boolean vanadium$resortDigestActive() {
		if (!vanadium$digestHealthResolved) {
			vanadium$digestHealthActive = MixinHealth.isApplied("SectionOcclusionGraphDigestMixin")
				&& MixinHealth.isApplied("TerrainLevelRendererChunkBatchMixin");
			vanadium$digestHealthResolved = true;
		}
		return vanadium$digestHealthActive && !MixinHealth.hasFailed("SectionOcclusionGraphDigestMixin");
	}

	/**
	 * @author Vanadium
	 * @reason Zero-allocation translucent resort sweep (avoids per-frame CallbackInfo, BlockPos,
	 *         TranslucencyPointOfView, and iterator churn) with exact vanilla fallback when disabled.
	 */
	@Overwrite
	private void scheduleTranslucentSectionResort(Vec3 cameraPos) {
		if (!VanadiumCommon.config().terrainFastFrustumAndGrid) {
			this.vanadium$resortSwept = false;
			if (this.visibleSections.isEmpty()) {
				return;
			}
			BlockPos blockPos = BlockPos.containing(cameraPos);
			boolean changedBlockPos = !blockPos.equals(this.lastTranslucentSortBlockPos);
			TranslucencyPointOfView pov = new TranslucencyPointOfView();
			for (SectionRenderDispatcher.RenderSection section : this.nearbyVisibleSections) {
				this.scheduleResort(section, pov, cameraPos, changedBlockPos, true);
			}
			this.translucencyResortIterationIndex %= this.visibleSections.size();
			int steps = Math.max(this.visibleSections.size() / 8, 15);
			while (steps-- > 0) {
				int idx = this.translucencyResortIterationIndex++ % this.visibleSections.size();
				this.scheduleResort(this.visibleSections.get(idx), pov, cameraPos, changedBlockPos, false);
			}
			this.lastTranslucentSortBlockPos = blockPos;
			return;
		}
		int visSize = this.visibleSections.size();
		if (visSize == 0) {
			return;
		}
		int bx = Mth.floor(cameraPos.x);
		int by = Mth.floor(cameraPos.y);
		int bz = Mth.floor(cameraPos.z);
		BlockPos lastPos = this.lastTranslucentSortBlockPos;
		boolean changedBlockPos = lastPos == null || lastPos.getX() != bx || lastPos.getY() != by || lastPos.getZ() != bz;
		long topo = TerrainTopology.topology();
		long visGen = TerrainTopology.visibleSections();

		// When the digest mixins are healthy, compare list CONTENT instead of the per-refill
		// epoch: rotation-only frames refill identical content and must not reset the sweep.
		boolean digestActive = vanadium$resortDigestActive();
		boolean listUnchanged = digestActive
			? TerrainTopology.visibleSectionsDigest1 == this.vanadium$lastSweptDigest1
				&& TerrainTopology.visibleSectionsDigest2 == this.vanadium$lastSweptDigest2
				&& TerrainTopology.visibleSectionsDigestSize == this.vanadium$lastSweptDigestSize
				&& visSize == this.vanadium$lastSweptDigestSize
			: visGen == this.vanadium$lastResortVisGen;

		if (!changedBlockPos && this.vanadium$resortSwept
			&& topo == this.vanadium$lastResortTopology
			&& listUnchanged) {
			return;
		}
		if (changedBlockPos || topo != this.vanadium$lastResortTopology || !listUnchanged) {
			this.vanadium$resortSwept = false;
			this.vanadium$sweptCount = 0;
			this.vanadium$lastResortTopology = topo;
			this.vanadium$lastResortVisGen = visGen;
			this.vanadium$lastSweptDigest1 = TerrainTopology.visibleSectionsDigest1;
			this.vanadium$lastSweptDigest2 = TerrainTopology.visibleSectionsDigest2;
			this.vanadium$lastSweptDigestSize = digestActive ? visSize : -1;
		}

		TranslucencyPointOfView pov = this.vanadium$pov;
		boolean useHook = VANADIUM$SWAP_HOOK;

		Object[] nearby = this.nearbyVisibleSections.elements();
		for (int i = 0, n = this.nearbyVisibleSections.size(); i < n; i++) {
			vanadium$checkSection((SectionRenderDispatcher.RenderSection) nearby[i], pov, cameraPos, changedBlockPos, true, useHook);
		}

		int idx = this.translucencyResortIterationIndex % visSize;
		int steps = Math.max(visSize / 8, 15);
		Object[] visible = this.visibleSections.elements();
		for (int remaining = steps; remaining > 0; remaining--) {
			SectionRenderDispatcher.RenderSection section = (SectionRenderDispatcher.RenderSection) visible[idx];
			idx++;
			if (idx >= visSize) {
				idx = 0;
			}
			vanadium$checkSection(section, pov, cameraPos, changedBlockPos, false, useHook);
		}
		this.translucencyResortIterationIndex = idx;

		if (changedBlockPos) {
			this.vanadium$lastSortPos.set(bx, by, bz);
			this.lastTranslucentSortBlockPos = this.vanadium$lastSortPos;
			this.vanadium$sweptCount = 0;
		} else {
			int swept = this.vanadium$sweptCount + steps;
			if (swept >= visSize) {
				this.vanadium$sweptCount = visSize;
				this.vanadium$resortSwept = true;
			} else {
				this.vanadium$sweptCount = swept;
			}
		}
	}

	@Unique
	private static void vanadium$checkSection(
		SectionRenderDispatcher.RenderSection section,
		TranslucencyPointOfView pov,
		Vec3 cameraPos,
		boolean changedBlockPos,
		boolean nearby,
		boolean useHook
	) {
		if (useHook) {
			SectionMeshRenderCache cache = ((SectionMeshSwapHook) section).vanadium$compiledCache();
			if (cache == null || cache.vanadium$draw(ChunkSectionLayer.TRANSLUCENT.ordinal()) == null) {
				return;
			}
		} else if (!section.hasTranslucentGeometry()) {
			return;
		}
		if (section.transparencyResortingScheduled()) {
			return;
		}
		pov.set(cameraPos, section.getSectionNode());
		boolean changedPov = section.getSectionMesh().isDifferentPointOfView(pov);
		boolean forceAxisOrNearby = changedBlockPos && (pov.isAxisAligned() || nearby);
		if ((forceAxisOrNearby || changedPov) && section.hasTranslucentGeometry()) {
			section.resortTransparency();
		}
	}
}
