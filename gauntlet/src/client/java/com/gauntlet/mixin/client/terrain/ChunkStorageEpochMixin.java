package com.gauntlet.mixin.client.terrain;

import com.gauntlet.render.terrain.TerrainTopology;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(net.minecraft.client.multiplayer.ClientChunkCache.class)
abstract class ChunkStorageEpochMixin {
	@Inject(method = "updateViewRadius", at = @At("RETURN"))
	private void gauntlet$changed(CallbackInfo ci) {
		TerrainTopology.bumpLoadedChunks();
	}
}
