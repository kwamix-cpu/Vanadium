package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.RegionSnapshotCache;
import com.google.common.collect.ImmutableMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.IdentityHashMap;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.*;

@Mixin(value = RenderRegionCache.class, priority = 500)
abstract class RenderRegionCacheMixin implements RegionSnapshotCache {
	@Shadow @Final private Long2ObjectMap<SectionCopy> sectionCopyCache;
	@Unique private IdentityHashMap<LevelChunk, ImmutableMap<BlockPos, BlockEntity>> vanadium$entities;

	@Override
	public void vanadium$clearCopies() {
		sectionCopyCache.clear();
		if (vanadium$entities == null) vanadium$entities = new IdentityHashMap<>();
		else vanadium$entities.clear();
	}

	/** @author Vanadium
	 * @reason Avoid capturing Level and coordinates per lookup. Scope BE sharing to pooled extracts. */
	@Overwrite
	private SectionCopy getSectionDataCopy(Level level, int x, int y, int z) {
		long key = SectionPos.asLong(x, y, z);
		SectionCopy copy = sectionCopyCache.get(key);
		if (copy != null) return copy;
		LevelChunk chunk = level.getChunk(x, z);
		var previous = RegionSnapshotCache.ACTIVE.get();
		RegionSnapshotCache.ACTIVE.set(vanadium$entities);
		try {
			copy = new SectionCopy(chunk, chunk.getSectionIndexFromSectionY(y));
		} finally {
			RegionSnapshotCache.ACTIVE.set(previous);
		}
		sectionCopyCache.put(key, copy);
		return copy;
	}
}
