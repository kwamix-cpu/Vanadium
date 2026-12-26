package com.gauntlet.mixin.client.backend;

import com.gauntlet.render.backend.GlTextureMipState;
import com.mojang.blaze3d.opengl.GlTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static org.lwjgl.opengl.GL12C.GL_TEXTURE_BASE_LEVEL;

@Mixin(GlTexture.class)
abstract class GlTextureMixin implements GlTextureMipState {
	@Unique private long gauntlet$mipGeneration = -1;
	@Unique private int gauntlet$baseMip = -1;
	@Unique private int gauntlet$maxMip = -1;

	@Inject(method = "close", at = @At("HEAD"))
	private void gauntlet$resetMipStateOnClose(CallbackInfo ci) {
		gauntlet$mipGeneration = -1;
		gauntlet$baseMip = -1;
		gauntlet$maxMip = -1;
	}

	@Override
	public boolean gauntlet$hasMipParameter(int parameter, int level, long generation) {
		return gauntlet$mipGeneration == generation
			&& (parameter == GL_TEXTURE_BASE_LEVEL ? gauntlet$baseMip : gauntlet$maxMip) == level;
	}

	@Override
	public void gauntlet$recordMipParameter(int parameter, int level, long generation) {
		if (gauntlet$mipGeneration != generation) {
			gauntlet$mipGeneration = generation;
			gauntlet$baseMip = -1;
			gauntlet$maxMip = -1;
		}
		if (parameter == GL_TEXTURE_BASE_LEVEL) {
			gauntlet$baseMip = level;
		} else {
			gauntlet$maxMip = level;
		}
	}
}
