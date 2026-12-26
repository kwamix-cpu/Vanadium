package com.vanadium.mixin.client.engine;

import com.vanadium.render.instancing.TextureOpacity;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Downloaded player skins. The pixels stay in memory, so the scan waits until a model asks and
 * textures that upload often (maps, light) never pay for it.
 */
@Mixin(DynamicTexture.class)
abstract class DynamicTextureOpacityMixin implements TextureOpacity {
	@Shadow private NativeImage pixels;
	@Unique private int vanadium$opacity = UNKNOWN;

	@Inject(method = "upload", at = @At("HEAD"))
	private void vanadium$contentsChanged(CallbackInfo ci) {
		this.vanadium$opacity = UNKNOWN;
	}

	@Override
	public boolean vanadium$opaqueOrClear() {
		// A subclass may upload in its own way.
		if ((Object) this.getClass() != DynamicTexture.class) {
			return false;
		}
		int opacity = this.vanadium$opacity;
		if (opacity == UNKNOWN) {
			this.vanadium$opacity = opacity = TextureOpacity.scan(this.pixels);
		}
		return opacity == OPAQUE_OR_CLEAR;
	}
}
