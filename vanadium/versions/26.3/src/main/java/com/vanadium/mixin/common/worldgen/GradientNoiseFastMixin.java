package com.vanadium.mixin.common.worldgen;

import com.vanadium.core.math.FastNoiseMath;
import net.minecraft.world.level.levelgen.synth.GradientNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Replaces {@code GRADIENT[hash & 15]} record lookup and {@code int -> float} conversions in 26.3
 * {@link GradientNoise#gradDot(int, float, float, float)} with L1-resident flat float tables.
 */
@Mixin(value = GradientNoise.class, priority = 500)
abstract class GradientNoiseFastMixin {
	/**
	 * @author Vanadium
	 * @reason Flat primitive float gradient tables avoid object array dereference and int-to-float casts.
	 */
	@Overwrite
	protected static float gradDot(int hash, float x, float y, float z) {
		return FastNoiseMath.gradDotF(hash, x, y, z);
	}
}
