package com.vanadium.mixin.common;

import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;

/** Hoppers ask for these slots all the time. The answer never changes, so it is not allocated each time. */
@Mixin(targets = "net.minecraft.world.level.block.ComposterBlock$InputContainer", priority = 500)
abstract class ComposterInputSlotsMixin {
	@Unique private static final int[] NO_SLOTS = {};
	@Unique private static final int[] ONE_SLOT = {0};

	/**
	 * @author Vanadium
	 * @reason See the class comment.
	 */
	@Overwrite
	public int[] getSlotsForFace(Direction direction) {
		return direction == Direction.UP ? ONE_SLOT : NO_SLOTS;
	}
}
