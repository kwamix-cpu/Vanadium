package com.vanadium.mixin.client.engine;

import com.vanadium.engine.client.ReleasableSprite;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(SpriteContents.class)
abstract class SpriteContentsMixin implements ReleasableSprite {
    @Shadow private NativeImage[] byMipLevel;
    @Shadow public abstract void increaseMipLevel(int level);
    @Unique private int vanadium$releasedLevel;

    @Override
    public void vanadium$releaseMipmaps() {
        NativeImage[] levels = byMipLevel;
        if (levels.length < 2 || getClass() != (Class<?>) SpriteContents.class) return;
        byMipLevel = new NativeImage[]{levels[0]};
        vanadium$releasedLevel = levels.length - 1;
        for (int i = 1; i < levels.length; i++) levels[i].close();
    }

    @Unique private void vanadium$restoreLevels() {
        if (vanadium$releasedLevel >= byMipLevel.length) increaseMipLevel(vanadium$releasedLevel);
    }

    @Inject(method = "uploadFirstFrame", at = @At("HEAD"))
    private void vanadium$restoreForUpload(GpuTexture texture, int level, CallbackInfo ci) {
        if (level >= byMipLevel.length) vanadium$restoreLevels();
    }

    @Inject(method = "createAnimationState", at = @At("HEAD"))
    private void vanadium$restoreForAnimation(GpuBufferSlice slice, int index, CallbackInfoReturnable<?> ci) {
        vanadium$restoreLevels();
    }
}
