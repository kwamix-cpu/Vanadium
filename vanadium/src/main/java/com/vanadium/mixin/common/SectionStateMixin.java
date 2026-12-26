package com.vanadium.mixin.common;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.math.ChunkMath;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.chunk.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelChunkSection.class)
abstract class SectionStateMixin {
    @WrapOperation(method = {"getBlockState", "getFluidState"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/PalettedContainer;get(III)Ljava/lang/Object;"))
    private Object vanadium$getState(PalettedContainer<?> states, int x, int y, int z, Operation<Object> original) {
        if (VanadiumCommon.config().engineFastChunkLookup && states.getClass() == PalettedContainer.class
                && states instanceof PaletteIndexAccessor<?> indexed) {
            return indexed.vanadium$getIndexed(ChunkMath.sectionIndex(x, y, z));
        }
        return original.call(states, x, y, z);
    }
}
