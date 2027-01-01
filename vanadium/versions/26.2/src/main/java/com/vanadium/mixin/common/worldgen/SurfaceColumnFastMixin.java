package com.vanadium.mixin.common.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Caches the current {@link LevelChunkSection} across vertical column reads inside MC 26.2's
 * {@code SurfaceSystem$1} ({@code BlockColumn} used by {@code buildSurface}) and caches
 * {@code getHeightAccessorForGeneration()} once per column object for {@code setBlock}.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.SurfaceSystem$1", priority = 500)
abstract class SurfaceColumnFastMixin {
	@Shadow @Final ChunkAccess val$protoChunk;
	@Shadow @Final BlockPos.MutableBlockPos val$columnPos;

	@Unique private byte vanadium$mode; // 0 = unknown, 1 = fast ProtoChunk, 2 = vanilla fallback
	@Unique private int vanadium$chunkMinY;
	@Unique private int vanadium$chunkMaxYExcl;
	@Unique private int vanadium$minSectionY;
	@Unique private int vanadium$secIdx = Integer.MIN_VALUE;
	@Unique private LevelChunkSection vanadium$sec;
	@Unique private LevelHeightAccessor vanadium$genHeight;

	/**
	 * @author Vanadium
	 * @reason Reuses the active LevelChunkSection across vertical column reads in buildSurface.
	 */
	@Overwrite
	public BlockState getBlock(int y) {
		BlockPos.MutableBlockPos pos = this.val$columnPos;
		ChunkAccess chunk = this.val$protoChunk;
		byte mode = this.vanadium$mode;
		if (mode == 0) {
			if (chunk.getClass() == ProtoChunk.class) {
				this.vanadium$chunkMinY = chunk.getMinY();
				this.vanadium$chunkMaxYExcl = this.vanadium$chunkMinY + chunk.getHeight();
				this.vanadium$minSectionY = chunk.getMinSectionY();
				mode = 1;
			} else {
				mode = 2;
			}
			this.vanadium$mode = mode;
		}
		if (mode != 1) {
			return chunk.getBlockState(pos.setY(y));
		}
		pos.setY(y);
		if (y < this.vanadium$chunkMinY || y >= this.vanadium$chunkMaxYExcl) {
			return Blocks.VOID_AIR.defaultBlockState();
		}
		int idx = (y >> 4) - this.vanadium$minSectionY;
		LevelChunkSection sec = this.vanadium$sec;
		if (idx != this.vanadium$secIdx) {
			sec = chunk.getSection(idx);
			this.vanadium$secIdx = idx;
			this.vanadium$sec = sec;
		}
		if (sec.hasOnlyAir()) {
			return Blocks.AIR.defaultBlockState();
		}
		return sec.getBlockState(pos.getX() & 15, y & 15, pos.getZ() & 15);
	}

	/**
	 * @author Vanadium
	 * @reason Caches getHeightAccessorForGeneration() once per SurfaceSystem$1 instance while preserving exact setBlock semantics.
	 */
	@Overwrite
	public void setBlock(int y, BlockState state) {
		ChunkAccess chunk = this.val$protoChunk;
		LevelHeightAccessor genHeight = this.vanadium$genHeight;
		if (genHeight == null) {
			genHeight = chunk.getHeightAccessorForGeneration();
			this.vanadium$genHeight = genHeight;
		}
		if (genHeight.isInsideBuildHeight(y)) {
			BlockPos.MutableBlockPos pos = this.val$columnPos;
			chunk.setBlockState(pos.setY(y), state);
			if (!state.getFluidState().isEmpty()) {
				chunk.markPosForPostProcessing(pos);
			}
		}
	}
}
