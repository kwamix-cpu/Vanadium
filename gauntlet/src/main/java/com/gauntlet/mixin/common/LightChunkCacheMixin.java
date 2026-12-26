package com.gauntlet.mixin.common;

import com.gauntlet.GauntletCommon;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(LightEngine.class)
abstract class LightChunkCacheMixin {
    @Shadow @Final private long[] lastChunkPos;

    @ModifyConstant(method = "<init>", constant = @Constant(intValue = 2), require = 2)
    private int gauntlet$capacity(int original) {
        return GauntletCommon.config().engineFastLighting ? 8 : original;
    }

    @ModifyConstant(method = {"getChunk"}, constant = @Constant(intValue = 2))
    private int gauntlet$scanLength(int original) {
        return lastChunkPos.length;
    }

    @ModifyConstant(method = "getChunk", constant = @Constant(intValue = 1, ordinal = 0))
    private int gauntlet$lastSlot(int original) {
        return lastChunkPos.length - 1;
    }
}
