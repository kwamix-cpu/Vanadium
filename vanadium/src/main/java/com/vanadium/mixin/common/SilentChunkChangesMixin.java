package com.vanadium.mixin.common;

import com.vanadium.engine.chunk.ChunkResave;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.LevelChunkTicks;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.Map;

/**
 * Furnace timers and scheduled block updates change without marking the chunk. Minecraft wrote them
 * down with the needless save after loading, so a chunk that has any is saved when it is unloaded.
 */
@Mixin(LevelChunk.class)
abstract class SilentChunkChangesMixin implements ChunkResave.Chunk {
	@Shadow @Final private Map<BlockPos, ?> tickersInLevel;
	@Shadow @Final private LevelChunkTicks<Block> blockTicks;
	@Shadow @Final private LevelChunkTicks<Fluid> fluidTicks;

	@Unique private boolean vanadium$skipped;

	@Override
	public void vanadium$skippedSave() {
		vanadium$skipped = true;
		if ((Object) this instanceof ChunkResave.Inhabited inhabited) {
			inhabited.vanadium$clearInhabitedChanged();
		}
	}

	@Override
	public boolean vanadium$takeSilentChanges() {
		if (!vanadium$skipped) return false;
		boolean inhabitedChanged = (Object) this instanceof ChunkResave.Inhabited inhabited
			&& inhabited.vanadium$takeInhabitedChanged();
		// Without changes it may still get some after this, for example when the game was only paused.
		if (!inhabitedChanged && tickersInLevel.isEmpty() && !vanadium$changed(blockTicks) && !vanadium$changed(fluidTicks)) return false;
		vanadium$skipped = false;
		return true;
	}

	@Unique
	private static boolean vanadium$changed(LevelChunkTicks<?> ticks) {
		// The time a waiting update still has is part of the save, and it ran on while the chunk was loaded.
		return ticks.count() > 0 || (Object) ticks instanceof ChunkResave.Ticks tracked && tracked.vanadium$changed();
	}
}
