package com.vanadium.mixin.client.engine;

import com.vanadium.render.pacing.VanadiumPacerRuntime;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lines finished frames up with the frame limit just before they are shown. */
@Mixin(value = Minecraft.class, priority = 10500)
abstract class MinecraftPrePresentPacingMixin {
	@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;flipFrame(Lcom/mojang/blaze3d/TracyFrameCapture;)V"))
	private void vanadium$onPrePresent(boolean advanceGameTime, CallbackInfo ci) {
		VanadiumPacerRuntime.onPrePresent();
	}

	@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;flipFrame(Lcom/mojang/blaze3d/TracyFrameCapture;)V", shift = At.Shift.AFTER))
	private void vanadium$onPostPresent(boolean advanceGameTime, CallbackInfo ci) {
		VanadiumPacerRuntime.onPostPresent();
	}
}
