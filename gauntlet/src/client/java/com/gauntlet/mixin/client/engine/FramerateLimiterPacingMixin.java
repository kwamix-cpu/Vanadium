package com.gauntlet.mixin.client.engine;

import com.gauntlet.render.pacing.GauntletPacerRuntime;
import net.minecraft.client.FramerateLimiter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla's {@code FramerateLimiter.limitDisplayFPS} with Gauntlet's adaptive pacer
 * when Gauntlet owns post-swap pacing (or cancels vanilla's wait when Gauntlet already paced at
 * frame head).
 */
@Mixin(value = FramerateLimiter.class, priority = 10500)
abstract class FramerateLimiterPacingMixin {
	@Inject(method = "limitDisplayFPS(I)V", at = @At("HEAD"), cancellable = true)
	private static void gauntlet$pacePostSwap(int fps, CallbackInfo ci) {
		if (GauntletPacerRuntime.onPostSwapLimit(fps)) {
			ci.cancel();
		}
	}
}
