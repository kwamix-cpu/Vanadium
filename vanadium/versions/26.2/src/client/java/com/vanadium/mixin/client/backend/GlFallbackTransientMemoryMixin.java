package com.vanadium.mixin.client.backend;

import com.vanadium.core.render.RetireRing;
import com.mojang.blaze3d.util.TransientBlockAllocator;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep fallback buffers alive until the GPU is done, unless Sodium handles retirement. */
// Split so the version rename of the outer class also reaches the nested class name.
@Mixin(targets = "com.mojang.blaze3d.opengl.GlTransientMemory" + "$Fallback")
abstract class GlFallbackTransientMemoryMixin {
	@Shadow @Final private TransientBlockAllocator<?> blockAllocator;
	@Unique private final RetireRing vanadium$inFlight = new RetireRing();

	@Redirect(method = "rotate", at = @At(value = "INVOKE", target = "Ljava/lang/Runnable;run()V"))
	private void vanadium$retireWhenGpuIsDone(Runnable retire) {
		vanadium$inFlight.push(retire);
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void vanadium$releaseOnClose(CallbackInfo ci) {
		vanadium$inFlight.drain();
		blockAllocator.close();
	}
}
