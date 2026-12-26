package com.gauntlet.mixin.common;

import com.gauntlet.GauntletCommon;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelChunk.class)
abstract class LevelChunkIndexMixin {
    @Unique private boolean gauntlet$fixedHeight;
    @Unique private int gauntlet$minSection;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void gauntlet$captureHeight(CallbackInfo ci) {
        LevelChunk chunk = (LevelChunk) (Object) this;
        if (chunk.getClass() == LevelChunk.class && GauntletCommon.config().engineFastChunkLookup) {
            gauntlet$minSection = chunk.getMinSectionY();
            gauntlet$fixedHeight = true;
        }
    }

    @Redirect(method = {"getBlockState", "getFluidState(III)Lnet/minecraft/world/level/material/FluidState;", "setBlockState"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunk;getSectionIndex(I)I"))
    private int gauntlet$sectionIndex(LevelChunk chunk, int y) {
        return gauntlet$fixedHeight ? (y >> 4) - gauntlet$minSection : chunk.getSectionIndex(y);
    }

    @Redirect(
        method = "clearAllBlockEntities",
        at = @At(value = "INVOKE", target = "Ljava/util/Map;values()Ljava/util/Collection;")
    )
    private Collection<?> gauntlet$skipEmptyBlockEntityValues(Map<?, ?> map) {
        return map.isEmpty() ? Collections.emptyList() : map.values();
    }

    @Redirect(
        method = "clearAllBlockEntities",
        at = @At(value = "INVOKE", target = "Ljava/util/Map;clear()V")
    )
    private void gauntlet$skipEmptyBlockEntityClear(Map<?, ?> map) {
        if (!map.isEmpty()) {
            map.clear();
        }
    }
}
