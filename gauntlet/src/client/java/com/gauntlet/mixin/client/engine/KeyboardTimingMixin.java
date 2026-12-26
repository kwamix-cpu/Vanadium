package com.gauntlet.mixin.client.engine;

import com.gauntlet.visuals.VisualsDiagnostics;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class KeyboardTimingMixin {
	@Inject(method = "keyPress", at = @At("HEAD"))
	private void gauntlet$countDispatch(CallbackInfo ci) {
		var probe = VisualsDiagnostics.inputProbe();
		if (probe != null) probe.keyEvent();
	}
}
