package com.vanadium.mixin.common;

import com.vanadium.VanadiumCommon;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(LightEngine.class)
abstract class LightChunkCacheMixin {
    @Shadow @Final private long[] lastChunkPos;

    @ModifyConstant(method = "<init>", constant = @Constant(intValue = 2), require = 2)
    private int vanadium$capacity(int original) {
        return VanadiumCommon.config().engineFastLighting ? 8 : original;
    }

    @ModifyConstant(method = {"getChunk"}, constant = @Constant(intValue = 2))
    private int vanadium$scanLength(int original) {
        return lastChunkPos.length;
    }

    @ModifyConstant(method = "getChunk", constant = @Constant(intValue = 1, ordinal = 0))
    private int vanadium$lastSlot(int original) {
        return lastChunkPos.length - 1;
    }
}
