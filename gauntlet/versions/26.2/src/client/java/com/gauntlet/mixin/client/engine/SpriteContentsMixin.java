package com.gauntlet.mixin.client.engine;

import com.gauntlet.engine.client.ReleasableSprite;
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
    @Unique private int gauntlet$releasedLevel;

    @Override
    public void gauntlet$releaseMipmaps() {
        NativeImage[] levels = byMipLevel;
        if (levels.length < 2 || getClass() != (Class<?>) SpriteContents.class) return;
        byMipLevel = new NativeImage[]{levels[0]};
        gauntlet$releasedLevel = levels.length - 1;
        for (int i = 1; i < levels.length; i++) levels[i].close();
    }

    @Unique private void gauntlet$restoreLevels() {
        if (gauntlet$releasedLevel >= byMipLevel.length) increaseMipLevel(gauntlet$releasedLevel);
    }

    @Inject(method = "uploadFirstFrame", at = @At("HEAD"))
    private void gauntlet$restoreForUpload(GpuTexture texture, int level, CallbackInfo ci) {
        if (level >= byMipLevel.length) gauntlet$restoreLevels();
    }

    @Inject(method = "createAnimationState", at = @At("HEAD"))
    private void gauntlet$restoreForAnimation(GpuBufferSlice slice, int index, CallbackInfoReturnable<?> ci) {
        gauntlet$restoreLevels();
    }
}
