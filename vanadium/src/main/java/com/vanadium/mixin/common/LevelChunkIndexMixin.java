package com.vanadium.mixin.common;

import com.vanadium.VanadiumCommon;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelChunk.class)
abstract class LevelChunkIndexMixin {
    @Unique private boolean vanadium$fixedHeight;
    @Unique private int vanadium$minSection;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void vanadium$captureHeight(CallbackInfo ci) {
        LevelChunk chunk = (LevelChunk) (Object) this;
        if (chunk.getClass() == LevelChunk.class && VanadiumCommon.config().engineFastChunkLookup) {
            vanadium$minSection = chunk.getMinSectionY();
            vanadium$fixedHeight = true;
        }
    }

    @Redirect(method = {"getBlockState", "getFluidState(III)Lnet/minecraft/world/level/material/FluidState;", "setBlockState"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunk;getSectionIndex(I)I"))
    private int vanadium$sectionIndex(LevelChunk chunk, int y) {
        return vanadium$fixedHeight ? (y >> 4) - vanadium$minSection : chunk.getSectionIndex(y);
    }

    @Redirect(
        method = "clearAllBlockEntities",
        at = @At(value = "INVOKE", target = "Ljava/util/Map;values()Ljava/util/Collection;")
    )
    private Collection<?> vanadium$skipEmptyBlockEntityValues(Map<?, ?> map) {
        return map.isEmpty() ? Collections.emptyList() : map.values();
    }

    @Redirect(
        method = "clearAllBlockEntities",
        at = @At(value = "INVOKE", target = "Ljava/util/Map;clear()V")
    )
    private void vanadium$skipEmptyBlockEntityClear(Map<?, ?> map) {
        if (!map.isEmpty()) {
            map.clear();
        }
    }
}
