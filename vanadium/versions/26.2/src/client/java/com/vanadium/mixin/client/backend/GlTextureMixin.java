package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.GlTextureMipState;
import com.mojang.blaze3d.opengl.GlTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static org.lwjgl.opengl.GL12C.GL_TEXTURE_BASE_LEVEL;

@Mixin(GlTexture.class)
abstract class GlTextureMixin implements GlTextureMipState {
	@Unique private long vanadium$mipGeneration = -1;
	@Unique private int vanadium$baseMip = -1;
	@Unique private int vanadium$maxMip = -1;

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$resetMipStateOnClose(CallbackInfo ci) {
		vanadium$mipGeneration = -1;
		vanadium$baseMip = -1;
		vanadium$maxMip = -1;
	}

	@Override
	public boolean vanadium$hasMipParameter(int parameter, int level, long generation) {
		return vanadium$mipGeneration == generation
			&& (parameter == GL_TEXTURE_BASE_LEVEL ? vanadium$baseMip : vanadium$maxMip) == level;
	}

	@Override
	public void vanadium$recordMipParameter(int parameter, int level, long generation) {
		if (vanadium$mipGeneration != generation) {
			vanadium$mipGeneration = generation;
			vanadium$baseMip = -1;
			vanadium$maxMip = -1;
		}
		if (parameter == GL_TEXTURE_BASE_LEVEL) {
			vanadium$baseMip = level;
		} else {
			vanadium$maxMip = level;
		}
	}
}
