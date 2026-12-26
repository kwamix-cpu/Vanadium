package com.vanadium.mixin.client.engine;

import com.vanadium.render.instancing.StillModels;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftStillTickMixin {
	@Inject(method = "tick", at = @At("HEAD"))
	private void vanadium$stillTick(CallbackInfo ci) {
		StillModels.tick();
	}
}
