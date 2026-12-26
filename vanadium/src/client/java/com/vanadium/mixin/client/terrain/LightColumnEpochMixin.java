package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.TerrainTopology;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(net.minecraft.world.level.lighting.LevelLightEngine.class)
abstract class LightColumnEpochMixin {
	@Inject(method = "setLightEnabled", at = @At("RETURN"))
	private void vanadium$changed(CallbackInfo ci) {
		if (net.minecraft.client.Minecraft.getInstance() == null || !net.minecraft.client.Minecraft.getInstance().isSameThread()) return;
		TerrainTopology.bumpLoadedChunks();
	}
}
