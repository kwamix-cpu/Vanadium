package com.vanadium.render.terrain;

import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;

/** The two rules of block shading that Minecraft words differently from version to version. */
final class BlockShade {
	private BlockShade() {}

	/** The side of the block whose brightness the quad takes. */
	static Direction side(BakedQuad quad) {
		return quad.materialInfo().shade() ? quad.direction() : Direction.UP;
	}

	/** Whether light passes a block when corners are blended. */
	static boolean clear(BlockState state, RenderSectionRegion region, BlockPos pos) {
		return state.getLightDampening() == 0 || !state.isViewBlocking(region, pos);
	}
}
