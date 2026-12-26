package com.gauntlet.render.terrain;

import net.minecraft.world.level.block.state.BlockState;

/**
 * Direct primitive-coordinate block access on immutable {@code SectionCopy} snapshots used
 * during chunk meshing.
 */
public interface SectionCopyFastAccess {
	BlockState gauntlet$uniformState();
	void gauntlet$buildHints();
	BlockState gauntlet$getBlockState(int x, int y, int z);
}
