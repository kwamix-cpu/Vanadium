package com.gauntlet.mixin.client.terrain;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.terrain.RotatingGridMath;
import com.gauntlet.core.terrain.SectionNeighborChecks;
import com.gauntlet.engine.client.ClientChunkCacheFastAccess;
import com.gauntlet.engine.client.ClientChunkStorageFastLookup;
import com.gauntlet.render.terrain.DirtySectionCandidates;
import com.gauntlet.render.terrain.RotatingSectionStorageFastAccess;
import com.gauntlet.render.terrain.SectionDirtyBitSink;
import com.gauntlet.render.terrain.SectionDirtyStateBinding;
import com.gauntlet.render.terrain.SectionUpdateTrackerFrameCache;
import com.gauntlet.render.terrain.TerrainTopology;
import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Arrays;
import net.minecraft.client.RotatingSectionStorage;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces 8 polymorphic {@code Level#getChunk(x, z, ChunkStatus.FULL, false)} calls per uncompiled
 * section inside {@link SectionUpdateTracker#hasAllNeighbors} with direct monomorphic lookups on
 * {@link ClientChunkStorageFastLookup} plus {@link LevelLightEngine#lightOnInColumn(long)}, and
 * memoizes column results across vertical sections within a single {@code LevelExtractor.extract}
 * pass (zero {@code CallbackInfoReturnable} allocation).
 */
@Mixin(SectionUpdateTracker.class)
abstract class SectionUpdateTrackerFastMixin implements SectionUpdateTrackerFrameCache, SectionDirtyBitSink {
	@Unique private static final int GAUNTLET$COL_CACHE_SIZE = 1024;
	@Unique private static final int GAUNTLET$STAMP_LIMIT = 0x40000000;
	// With very few visible sections, a direct bit scan costs less than copying the subset.
	@Unique private static final int GAUNTLET$MIN_CACHED_SECTIONS = 64;

	@Shadow @Final private RotatingSectionStorage<SectionUpdateTracker.SectionDirtyState> storage;

	@Shadow
	private boolean doesChunkExistAt(ClientLevel level, long sectionNode) {
		throw new AssertionError();
	}

	@Unique private boolean gauntlet$inExtractFrame;
	@Unique private int gauntlet$frameStamp = 1;
	@Unique private ClientLevel gauntlet$cachedLevel;
	@Unique private final long[] gauntlet$colKeys = new long[GAUNTLET$COL_CACHE_SIZE];
	@Unique private final int[] gauntlet$colStamps = new int[GAUNTLET$COL_CACHE_SIZE];
	@Unique private final long[] gauntlet$unitKeys = new long[GAUNTLET$COL_CACHE_SIZE];
	@Unique private final int[] gauntlet$unitStamps = new int[GAUNTLET$COL_CACHE_SIZE];
	@Unique private final SectionNeighborChecks<ClientChunkStorageFastLookup, LevelLightEngine> gauntlet$neighbors =
		new SectionNeighborChecks<>(GAUNTLET$COL_CACHE_SIZE, this::gauntlet$cachedNeighborReady);
	// Compact L1-resident mirror of SectionDirtyState.isDirty (5 KB at RD 20) avoiding per-section
	// pointer chases into 40,000+ scattered SectionDirtyState heap objects during visible scans.
	@Unique private long[] gauntlet$dirtyBits;
	@Unique private int gauntlet$dirtyCount;
	@Unique private volatile boolean gauntlet$dirtyBitsTainted;
	@Unique private final DirtySectionCandidates<SectionRenderDispatcher.RenderSection> gauntlet$candidates =
		new DirtySectionCandidates<>(section -> section.index);

	@Inject(method = "<init>", at = @At("TAIL"))
	private void gauntlet$initDirtyBits(CallbackInfo ci) {
		if (!(this.storage instanceof RotatingSectionStorageFastAccess fast)) {
			return;
		}
		RotatingSectionStorage.Value[] vals = fast.gauntlet$values();
		if (vals == null || vals.length == 0) {
			return;
		}
		long[] bits = new long[(vals.length + 63) >>> 6];
		int count = 0;
		for (int i = 0; i < vals.length; i++) {
			RotatingSectionStorage.Value v = vals[i];
			if (!(v instanceof SectionDirtyStateBinding binding)
				|| !(v instanceof SectionUpdateTracker.SectionDirtyState state)) {
				return;
			}
			binding.gauntlet$bindDirtySink(this, i);
			if (state.isDirty()) {
				bits[i >>> 6] |= (1L << i);
				count++;
			}
		}
		this.gauntlet$dirtyBits = bits;
		this.gauntlet$dirtyCount = count;
	}

	@Override
	public void gauntlet$setSlotDirty(int slot, boolean dirty) {
		if (!RenderSystem.isOnRenderThread()) {
			this.gauntlet$dirtyBitsTainted = true;
			return;
		}
		long[] bits = this.gauntlet$dirtyBits;
		if (bits == null) {
			return;
		}
		int word = slot >>> 6;
		long mask = 1L << slot;
		long prev = bits[word];
		if (dirty) {
			if ((prev & mask) == 0L) {
				this.gauntlet$candidates.invalidate();
				bits[word] = prev | mask;
				this.gauntlet$dirtyCount++;
			}
		} else if ((prev & mask) != 0L) {
			bits[word] = prev & ~mask;
			this.gauntlet$dirtyCount--;
			// Clears only shrink the ordered subset. Filter once on the next matching frame.
			this.gauntlet$candidates.cleared(bits);
		}
	}

	@Override
	public void gauntlet$beginExtractFrame() {
		int next = this.gauntlet$frameStamp + 1;
		if (next >= GAUNTLET$STAMP_LIMIT || next <= 0) {
			Arrays.fill(this.gauntlet$colStamps, 0);
			Arrays.fill(this.gauntlet$unitStamps, 0);
			next = 1;
		}
		this.gauntlet$frameStamp = next;
		this.gauntlet$cachedLevel = null;
		this.gauntlet$inExtractFrame = true;
	}

	@Override
	public void gauntlet$endExtractFrame() {
		this.gauntlet$inExtractFrame = false;
		this.gauntlet$cachedLevel = null;
	}

	@Override
	public boolean gauntlet$collectDirtyVisible(
		ViewArea viewArea,
		Object[] visibleElements,
		int size,
		ObjectArrayList<SectionRenderDispatcher.RenderSection> out
	) {
		out.clear();
		if (size <= 0) {
			return true;
		}
		if (!(this.storage instanceof RotatingSectionStorageFastAccess fast)) {
			return false;
		}
		RotatingGridMath.WindowState w = fast.gauntlet$window();
		RotatingSectionStorage.Value[] vals = fast.gauntlet$values();
		if (w == null || vals == null) {
			return false;
		}
		int minY = fast.gauntlet$minY();
		int gridY = fast.gauntlet$gridY();
		int gridXZ = fast.gauntlet$gridXZ();
		int minX = w.minX();
		int minZ = w.minZ();
		int baseX = w.baseXMod();
		int baseZ = w.baseZMod();
		long[] dirtyBits = !this.gauntlet$dirtyBitsTainted ? this.gauntlet$dirtyBits : null;
		if (dirtyBits != null && this.gauntlet$dirtyCount == 0) return true;
		// Both grids use RotatingSectionStorage. With equal dimensions and vertical origin,
		// RenderSection.index is the same modular slot even while the camera crosses a seam.
		// A clean slot lets us skip the volatile node read and all three coordinate conversions.
		// Dirty candidates still go through the bounds checks in case the two windows differ.
		boolean sharedSlots = dirtyBits != null && viewArea != null && viewArea.size() == vals.length
			&& viewArea.minSectionY() == minY && viewArea.maxSectionY() == minY + gridY - 1;
		// Waiting for a neighbor can keep the same sections dirty for many frames.
		// Reuse only the list. Extraction still checks lighting and budgets every time.
		boolean cacheable = sharedSlots && size >= GAUNTLET$MIN_CACHED_SECTIONS;
		long visibleEpoch = cacheable ? TerrainTopology.visibleSections() : 0L;
		long dirtyEpoch = cacheable ? TerrainTopology.dirtySections() : 0L;
		if (cacheable && this.gauntlet$candidates.restore(visibleElements, size, w, visibleEpoch, dirtyEpoch, out)) {
			return true;
		}
		for (int i = 0; i < size; i++) {
			SectionRenderDispatcher.RenderSection section =
				(SectionRenderDispatcher.RenderSection) visibleElements[i];
			if (sharedSlots) {
				int index = section.index;
				if (Integer.compareUnsigned(index, vals.length) < 0
					&& (dirtyBits[index >>> 6] & (1L << index)) == 0L) continue;
			}
			long node = section.getSectionNode();
			int dy = SectionPos.y(node) - minY;
			if (Integer.compareUnsigned(dy, gridY) >= 0) {
				continue;
			}
			int dx = SectionPos.x(node) - minX;
			if (Integer.compareUnsigned(dx, gridXZ) >= 0) {
				continue;
			}
			int dz = SectionPos.z(node) - minZ;
			if (Integer.compareUnsigned(dz, gridXZ) >= 0) {
				continue;
			}
			int gx = baseX + dx;
			if (gx >= gridXZ) {
				gx -= gridXZ;
			}
			int gz = baseZ + dz;
			if (gz >= gridXZ) {
				gz -= gridXZ;
			}
			int slot = (gz * gridY + dy) * gridXZ + gx;
			if (dirtyBits != null) {
				if ((dirtyBits[slot >>> 6] & (1L << slot)) != 0L) {
					// A candidate can only be pruned by index if that index is its actual slot.
					if (section.index != slot) cacheable = false;
					out.add(section);
				}
			} else if (vals[slot] instanceof SectionUpdateTracker.SectionDirtyState state && state.isDirty()) {
				out.add(section);
			}
		}
		if (cacheable) {
			this.gauntlet$candidates.save(visibleElements, size, w, visibleEpoch, dirtyEpoch, out);
		} else {
			this.gauntlet$candidates.invalidate();
		}
		return true;
	}

	@Unique
	private static boolean gauntlet$neighborReady(ClientChunkStorageFastLookup storage, LevelLightEngine lightEngine, int x, int z) {
		return storage.gauntlet$getChunkIfValid(x, z) != null
			&& lightEngine.lightOnInColumn(SectionPos.getZeroNode(x, z));
	}

	@Unique
	private boolean gauntlet$cachedNeighborReady(
		ClientChunkStorageFastLookup storage,
		LevelLightEngine lightEngine,
		int x,
		int z,
		int stamp
	) {
		long key = ((long) x << 32) | (z & 0xFFFFFFFFL);
		int slot = (x & 31) | ((z & 31) << 5);
		int st = this.gauntlet$unitStamps[slot];
		if ((st >>> 1) == stamp && this.gauntlet$unitKeys[slot] == key) {
			return (st & 1) != 0;
		}
		boolean ok = storage.gauntlet$getChunkIfValid(x, z) != null
			&& lightEngine.lightOnInColumn(SectionPos.getZeroNode(x, z));
		this.gauntlet$unitKeys[slot] = key;
		this.gauntlet$unitStamps[slot] = (stamp << 1) | (ok ? 1 : 0);
		return ok;
	}

	/**
	 * @author Gauntlet
	 * @reason Monomorphic chunk storage + light readiness check with single-frame per-column memoization and zero boxing.
	 */
	@Overwrite
	public boolean hasAllNeighbors(ClientLevel level, long sectionNode) {
		if (!GauntletCommon.config().engineFastChunkLookup
			|| !(level.getChunkSource() instanceof ClientChunkCacheFastAccess access)) {
			return this.doesChunkExistAt(level, SectionPos.offset(sectionNode, Direction.WEST))
				&& this.doesChunkExistAt(level, SectionPos.offset(sectionNode, Direction.NORTH))
				&& this.doesChunkExistAt(level, SectionPos.offset(sectionNode, Direction.EAST))
				&& this.doesChunkExistAt(level, SectionPos.offset(sectionNode, Direction.SOUTH))
				&& this.doesChunkExistAt(level, SectionPos.offset(sectionNode, -1, 0, -1))
				&& this.doesChunkExistAt(level, SectionPos.offset(sectionNode, -1, 0, 1))
				&& this.doesChunkExistAt(level, SectionPos.offset(sectionNode, 1, 0, -1))
				&& this.doesChunkExistAt(level, SectionPos.offset(sectionNode, 1, 0, 1));
		}
		ClientChunkStorageFastLookup storage = access.gauntlet$storageLookup();
		if (storage == null) {
			return false;
		}
		int cx = SectionPos.x(sectionNode);
		int cz = SectionPos.z(sectionNode);
		if (this.gauntlet$inExtractFrame) {
			if (this.gauntlet$cachedLevel != level) {
				if (this.gauntlet$cachedLevel != null) {
					this.gauntlet$beginExtractFrame();
				}
				this.gauntlet$cachedLevel = level;
			}
			long key = ((long) cx << 32) | (cz & 0xFFFFFFFFL);
			int slot = (cx & 31) | ((cz & 31) << 5);
			int stamp = this.gauntlet$frameStamp;
			int st = this.gauntlet$colStamps[slot];
			if ((st >>> 1) == stamp && this.gauntlet$colKeys[slot] == key) {
				return (st & 1) != 0;
			}
			LevelLightEngine light = level.getLightEngine();
			boolean ok = this.gauntlet$neighbors.allReady(slot, cx, cz, storage, light, stamp);
			this.gauntlet$colKeys[slot] = key;
			this.gauntlet$colStamps[slot] = (stamp << 1) | (ok ? 1 : 0);
			return ok;
		}
		LevelLightEngine light = level.getLightEngine();
		return gauntlet$neighborReady(storage, light, cx - 1, cz)
			&& gauntlet$neighborReady(storage, light, cx, cz - 1)
			&& gauntlet$neighborReady(storage, light, cx + 1, cz)
			&& gauntlet$neighborReady(storage, light, cx, cz + 1)
			&& gauntlet$neighborReady(storage, light, cx - 1, cz - 1)
			&& gauntlet$neighborReady(storage, light, cx - 1, cz + 1)
			&& gauntlet$neighborReady(storage, light, cx + 1, cz - 1)
			&& gauntlet$neighborReady(storage, light, cx + 1, cz + 1);
	}
}
