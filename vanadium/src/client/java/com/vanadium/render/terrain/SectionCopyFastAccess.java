package com.vanadium.render.terrain;

import net.minecraft.world.level.block.state.BlockState;

/**
 * Direct primitive-coordinate block access on immutable {@code SectionCopy} snapshots used
 * during chunk meshing.
 */
public interface SectionCopyFastAccess {
	BlockState vanadium$uniformState();
	void vanadium$buildHints();
	BlockState vanadium$getBlockState(int x, int y, int z);
}
