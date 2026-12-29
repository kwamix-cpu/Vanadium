package com.vanadium.mixin.client.engine;

import com.vanadium.engine.client.ModelInterning;
import com.vanadium.render.gui.HudPacer;
import net.minecraft.client.resources.model.ModelManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Model baking is complete. Drop the tables and any HUD image made with the previous models. */
@Mixin(ModelManager.class)
abstract class ModelManagerReloadMixin {
	@Inject(method = "apply", at = @At("RETURN"))
	private void vanadium$afterModelReload(CallbackInfo ci) {
		ModelInterning.onReloadComplete();
		HudPacer.forget();
	}
}
