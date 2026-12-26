package com.vanadium.mixin.client.engine;

import com.vanadium.render.pacing.VanadiumPacerRuntime;
import net.minecraft.client.FramerateLimiter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla's {@code FramerateLimiter.limitDisplayFPS} with Vanadium's adaptive pacer
 * when Vanadium owns post-swap pacing (or cancels vanilla's wait when Vanadium already paced at
 * frame head).
 */
@Mixin(value = FramerateLimiter.class, priority = 10500)
abstract class FramerateLimiterPacingMixin {
	@Inject(method = "limitDisplayFPS(I)V", at = @At("HEAD"), cancellable = true)
	private static void vanadium$pacePostSwap(int fps, CallbackInfo ci) {
		if (VanadiumPacerRuntime.onPostSwapLimit(fps)) {
			ci.cancel();
		}
	}
}
