package com.gauntlet.mixin.common;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.lighting.FastLightQueue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.*;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(LightEngine.class)
abstract class LightWorkMixin {
    @Shadow @Final private LongArrayFIFOQueue increaseQueue;
    @Unique private final FastLightQueue gauntlet$up = GauntletCommon.config().engineFastLighting ? new FastLightQueue() : null;
    @Unique private final FastLightQueue gauntlet$down = gauntlet$up == null ? null : new FastLightQueue();

    @Unique private FastLightQueue gauntlet$queue(LongArrayFIFOQueue queue) {
        return queue == increaseQueue ? gauntlet$up : gauntlet$down;
    }

    @WrapOperation(method = {"enqueueIncrease", "enqueueDecrease"}, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/LongArrayFIFOQueue;enqueue(J)V"))
    private void gauntlet$enqueue(LongArrayFIFOQueue queue, long word, Operation<Void> original) {
        if (gauntlet$up == null) original.call(queue, word);
        else gauntlet$queue(queue).add(word);
    }

    @WrapOperation(method = {"propagateIncreases", "propagateDecreases"}, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/LongArrayFIFOQueue;dequeueLong()J"))
    private long gauntlet$dequeue(LongArrayFIFOQueue queue, Operation<Long> original) {
        return gauntlet$up == null ? original.call(queue) : gauntlet$queue(queue).remove();
    }

    @WrapOperation(method = {"propagateIncreases", "propagateDecreases", "hasLightWork"}, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/LongArrayFIFOQueue;isEmpty()Z"))
    private boolean gauntlet$isEmpty(LongArrayFIFOQueue queue, Operation<Boolean> original) {
        return gauntlet$up == null ? original.call(queue) : gauntlet$queue(queue).isEmpty();
    }

    @ModifyConstant(method = "runLightUpdates", constant = @Constant(intValue = 512))
    private int gauntlet$retainSmallBursts(int original) {
        return GauntletCommon.config().engineFastLighting ? 2048 : original;
    }

    @Redirect(
        method = "runLightUpdates",
        at = @At(
            value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;iterator()Lit/unimi/dsi/fastutil/longs/LongIterator;"
        )
    )
    private LongIterator gauntlet$skipEmptyBlockNodesIterator(LongOpenHashSet set) {
        return set.isEmpty() ? LongIterators.EMPTY_ITERATOR : set.iterator();
    }

    @Redirect(
        method = "runLightUpdates",
        at = @At(
            value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;clear()V"
        )
    )
    private void gauntlet$skipEmptyBlockNodesClear(LongOpenHashSet set) {
        if (!set.isEmpty()) {
            set.clear();
        }
    }
}
