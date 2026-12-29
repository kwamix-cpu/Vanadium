package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.LegacyGlDxgiBridge;
import com.mojang.blaze3d.platform.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tracks VSync state changes and destroys {@code GlDxgiAsyncPresenter} before GLFW tears down the
 * window and OpenGL context on OpenGL-only releases (26.1.2 and 1.21.11).
 */
@Mixin(Window.class)
abstract class WindowDxgiLifecycleMixin {
	@Inject(method = "updateVsync", at = @At("HEAD"))
	private void vanadium$onUpdateVsync(boolean vsync, CallbackInfo ci) {
		LegacyGlDxgiBridge.onVsyncChanged(vsync);
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$onWindowClose(CallbackInfo ci) {
		LegacyGlDxgiBridge.onWindowClose();
	}
}
