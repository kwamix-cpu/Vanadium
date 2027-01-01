package com.vanadium.mixin.client.terrain;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.terrain.RotatingGridMath;
import com.vanadium.core.terrain.SectionNeighborChecks;
import com.vanadium.engine.client.ClientChunkCacheFastAccess;
import com.vanadium.engine.client.ClientChunkStorageFastLookup;
import com.vanadium.render.terrain.DirtySectionCandidates;
import com.vanadium.render.terrain.RotatingSectionStorageFastAccess;
import com.vanadium.render.terrain.SectionDirtyBitSink;
import com.vanadium.render.terrain.SectionDirtyStateBinding;
import com.vanadium.render.terrain.SectionUpdateTrackerFrameCache;
import com.vanadium.render.terrain.TerrainTopology;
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
@Mixin(value = SectionUpdateTracker.class, priority = 500)
abstract class SectionUpdateTrackerFastMixin implements SectionUpdateTrackerFrameCache, SectionDirtyBitSink {
	@Unique private static final int VANADIUM$COL_CACHE_SIZE = 1024;
	@Unique private static final int VANADIUM$STAMP_LIMIT = 0x40000000;
	// With very few visible sections, a direct bit scan costs less than copying the subset.
	@Unique private static final int VANADIUM$MIN_CACHED_SECTIONS = 64;

	@Shadow @Final private RotatingSectionStorage<SectionUpdateTracker.SectionDirtyState> storage;

	@Shadow
	private boolean doesChunkExistAt(ClientLevel level, long sectionNode) {
		throw new AssertionError();
	}

	@Unique private boolean vanadium$inExtractFrame;
	@Unique private int vanadium$frameStamp = 1;
	@Unique private ClientLevel vanadium$cachedLevel;
	@Unique private final long[] vanadium$colKeys = new long[VANADIUM$COL_CACHE_SIZE];
	@Unique private final int[] vanadium$colStamps = new int[VANADIUM$COL_CACHE_SIZE];
	@Unique private final long[] vanadium$unitKeys = new long[VANADIUM$COL_CACHE_SIZE];
	@Unique private final int[] vanadium$unitStamps = new int[VANADIUM$COL_CACHE_SIZE];
	@Unique private final SectionNeighborChecks<ClientChunkStorageFastLookup, LevelLightEngine> vanadium$neighbors =
		new SectionNeighborChecks<>(VANADIUM$COL_CACHE_SIZE, this::vanadium$cachedNeighborReady);
	// Compact L1-resident mirror of SectionDirtyState.isDirty (5 KB at RD 20) avoiding per-section
	// pointer chases into 40,000+ scattered SectionDirtyState heap objects during visible scans.
	@Unique private long[] vanadium$dirtyBits;
	@Unique private int vanadium$dirtyCount;
	@Unique private volatile boolean vanadium$dirtyBitsTainted;
	@Unique private final DirtySectionCandidates<SectionRenderDispatcher.RenderSection> vanadium$candidates =
		new DirtySectionCandidates<>(section -> section.index);

	@Inject(method = "<init>", at = @At("TAIL"))
	private void vanadium$initDirtyBits(CallbackInfo ci) {
		if (!(this.storage instanceof RotatingSectionStorageFastAccess fast)) {
			return;
		}
		RotatingSectionStorage.Value[] vals = fast.vanadium$values();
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
			binding.vanadium$bindDirtySink(this, i);
			if (state.isDirty()) {
				bits[i >>> 6] |= (1L << i);
				count++;
			}
		}
		this.vanadium$dirtyBits = bits;
		this.vanadium$dirtyCount = count;
	}

	@Override
	public void vanadium$setSlotDirty(int slot, boolean dirty) {
		if (!RenderSystem.isOnRenderThread()) {
			this.vanadium$dirtyBitsTainted = true;
			return;
		}
		long[] bits = this.vanadium$dirtyBits;
		if (bits == null) {
			return;
		}
		int word = slot >>> 6;
		long mask = 1L << slot;
		long prev = bits[word];
		if (dirty) {
			if ((prev & mask) == 0L) {
				this.vanadium$candidates.invalidate();
				bits[word] = prev | mask;
				this.vanadium$dirtyCount++;
			}
		} else if ((prev & mask) != 0L) {
			bits[word] = prev & ~mask;
			this.vanadium$dirtyCount--;
			// Clears only shrink the ordered subset. Filter once on the next matching frame.
			this.vanadium$candidates.cleared(bits);
		}
	}

	@Override
	public void vanadium$beginExtractFrame() {
		int next = this.vanadium$frameStamp + 1;
		if (next >= VANADIUM$STAMP_LIMIT || next <= 0) {
			Arrays.fill(this.vanadium$colStamps, 0);
			Arrays.fill(this.vanadium$unitStamps, 0);
			next = 1;
		}
		this.vanadium$frameStamp = next;
		this.vanadium$cachedLevel = null;
		this.vanadium$inExtractFrame = true;
	}

	@Override
	public void vanadium$endExtractFrame() {
		this.vanadium$inExtractFrame = false;
		this.vanadium$cachedLevel = null;
	}

	@Override
	public boolean vanadium$collectDirtyVisible(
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
		RotatingGridMath.WindowState w = fast.vanadium$window();
		RotatingSectionStorage.Value[] vals = fast.vanadium$values();
		if (w == null || vals == null) {
			return false;
		}
		int minY = fast.vanadium$minY();
		int gridY = fast.vanadium$gridY();
		int gridXZ = fast.vanadium$gridXZ();
		int minX = w.minX();
		int minZ = w.minZ();
		int baseX = w.baseXMod();
		int baseZ = w.baseZMod();
		long[] dirtyBits = !this.vanadium$dirtyBitsTainted ? this.vanadium$dirtyBits : null;
		if (dirtyBits != null && this.vanadium$dirtyCount == 0) return true;
		// Both grids use RotatingSectionStorage. With equal dimensions and vertical origin,
		// RenderSection.index is the same modular slot even while the camera crosses a seam.
		// A clean slot lets us skip the volatile node read and all three coordinate conversions.
		// Dirty candidates still go through the bounds checks in case the two windows differ.
		boolean sharedSlots = dirtyBits != null && viewArea != null && viewArea.size() == vals.length
			&& viewArea.minSectionY() == minY && viewArea.maxSectionY() == minY + gridY - 1;
		// Waiting for a neighbor can keep the same sections dirty for many frames.
		// Reuse only the list. Extraction still checks lighting and budgets every time.
		boolean cacheable = sharedSlots && size >= VANADIUM$MIN_CACHED_SECTIONS;
		long visibleEpoch = cacheable ? TerrainTopology.visibleSections() : 0L;
		long dirtyEpoch = cacheable ? TerrainTopology.dirtySections() : 0L;
		if (cacheable && this.vanadium$candidates.restore(visibleElements, size, w, visibleEpoch, dirtyEpoch, out)) {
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
			this.vanadium$candidates.save(visibleElements, size, w, visibleEpoch, dirtyEpoch, out);
		} else {
			this.vanadium$candidates.invalidate();
		}
		return true;
	}

	@Unique
	private static boolean vanadium$neighborReady(ClientChunkStorageFastLookup storage, LevelLightEngine lightEngine, int x, int z) {
		return storage.vanadium$getChunkIfValid(x, z) != null
			&& lightEngine.lightOnInColumn(SectionPos.getZeroNode(x, z));
	}

	@Unique
	private boolean vanadium$cachedNeighborReady(
		ClientChunkStorageFastLookup storage,
		LevelLightEngine lightEngine,
		int x,
		int z,
		int stamp
	) {
		long key = ((long) x << 32) | (z & 0xFFFFFFFFL);
		int slot = (x & 31) | ((z & 31) << 5);
		int st = this.vanadium$unitStamps[slot];
		if ((st >>> 1) == stamp && this.vanadium$unitKeys[slot] == key) {
			return (st & 1) != 0;
		}
		boolean ok = storage.vanadium$getChunkIfValid(x, z) != null
			&& lightEngine.lightOnInColumn(SectionPos.getZeroNode(x, z));
		this.vanadium$unitKeys[slot] = key;
		this.vanadium$unitStamps[slot] = (stamp << 1) | (ok ? 1 : 0);
		return ok;
	}

	/**
	 * @author Vanadium
	 * @reason Monomorphic chunk storage + light readiness check with single-frame per-column memoization and zero boxing.
	 */
	@Overwrite
	public boolean hasAllNeighbors(ClientLevel level, long sectionNode) {
		if (!VanadiumCommon.config().engineFastChunkLookup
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
		ClientChunkStorageFastLookup storage = access.vanadium$storageLookup();
		if (storage == null) {
			return false;
		}
		int cx = SectionPos.x(sectionNode);
		int cz = SectionPos.z(sectionNode);
		if (this.vanadium$inExtractFrame) {
			if (this.vanadium$cachedLevel != level) {
				if (this.vanadium$cachedLevel != null) {
					this.vanadium$beginExtractFrame();
				}
				this.vanadium$cachedLevel = level;
			}
			long key = ((long) cx << 32) | (cz & 0xFFFFFFFFL);
			int slot = (cx & 31) | ((cz & 31) << 5);
			int stamp = this.vanadium$frameStamp;
			int st = this.vanadium$colStamps[slot];
			if ((st >>> 1) == stamp && this.vanadium$colKeys[slot] == key) {
				return (st & 1) != 0;
			}
			LevelLightEngine light = level.getLightEngine();
			boolean ok = this.vanadium$neighbors.allReady(slot, cx, cz, storage, light, stamp);
			this.vanadium$colKeys[slot] = key;
			this.vanadium$colStamps[slot] = (stamp << 1) | (ok ? 1 : 0);
			return ok;
		}
		LevelLightEngine light = level.getLightEngine();
		return vanadium$neighborReady(storage, light, cx - 1, cz)
			&& vanadium$neighborReady(storage, light, cx, cz - 1)
			&& vanadium$neighborReady(storage, light, cx + 1, cz)
			&& vanadium$neighborReady(storage, light, cx, cz + 1)
			&& vanadium$neighborReady(storage, light, cx - 1, cz - 1)
			&& vanadium$neighborReady(storage, light, cx - 1, cz + 1)
			&& vanadium$neighborReady(storage, light, cx + 1, cz - 1)
			&& vanadium$neighborReady(storage, light, cx + 1, cz + 1);
	}
}
