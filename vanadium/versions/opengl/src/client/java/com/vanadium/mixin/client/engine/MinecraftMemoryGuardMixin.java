package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import com.vanadium.engine.StateInterning;
import com.vanadium.render.culling.EntityOcclusionManager;
import com.vanadium.render.gui.HudPacer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Trims interning tables on world unload for OpenGL-only versions. */
@Mixin(Minecraft.class)
abstract class MinecraftMemoryGuardMixin {
	@Inject(method = "clearClientLevel(Lnet/minecraft/client/gui/screens/Screen;)V", at = @At("TAIL"))
	private void vanadium$onWorldUnload(Screen screen, CallbackInfo ci) {
		HudPacer.forget();
		EntityOcclusionManager.reset(null);
		if (VanadiumCommon.config().memoryLeakGuard) {
			StateInterning.trim();
		}
	}
}
