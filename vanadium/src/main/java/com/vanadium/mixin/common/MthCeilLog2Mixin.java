package com.vanadium.mixin.common;

import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/** One count-leading-zeros instruction instead of eleven steps and a table. Same result for every int. */
@Mixin(value = Mth.class, priority = 500)
abstract class MthCeilLog2Mixin {
	/**
	 * @author Vanadium
	 * @reason See the class comment.
	 */
	@Overwrite
	public static int ceillog2(int input) {
		return 32 - Integer.numberOfLeadingZeros(input - 1) & 31;
	}
}
