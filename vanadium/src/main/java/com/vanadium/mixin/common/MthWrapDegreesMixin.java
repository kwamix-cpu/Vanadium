package com.vanadium.mixin.common;

import com.vanadium.core.math.Degrees;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/** Every mob turns its head and body through this several times a frame. See {@link Degrees#wrap}. */
@Mixin(value = Mth.class, priority = 500)
abstract class MthWrapDegreesMixin {
	/**
	 * @author Vanadium
	 * @reason See the class comment.
	 */
	@Overwrite
	public static float wrapDegrees(float angle) {
		return Degrees.wrap(angle);
	}
}
