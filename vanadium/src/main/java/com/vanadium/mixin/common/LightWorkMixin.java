package com.vanadium.mixin.common;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.lighting.FastLightQueue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.longs.*;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(LightEngine.class)
abstract class LightWorkMixin {
    @Shadow @Final private LongArrayFIFOQueue increaseQueue;
    @Unique private final FastLightQueue vanadium$up = VanadiumCommon.config().engineFastLighting ? new FastLightQueue() : null;
    @Unique private final FastLightQueue vanadium$down = vanadium$up == null ? null : new FastLightQueue();

    @Unique private FastLightQueue vanadium$queue(LongArrayFIFOQueue queue) {
        return queue == increaseQueue ? vanadium$up : vanadium$down;
    }

    @WrapOperation(method = {"enqueueIncrease", "enqueueDecrease"}, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/LongArrayFIFOQueue;enqueue(J)V"))
    private void vanadium$enqueue(LongArrayFIFOQueue queue, long word, Operation<Void> original) {
        if (vanadium$up == null) original.call(queue, word);
        else vanadium$queue(queue).add(word);
    }

    @WrapOperation(method = {"propagateIncreases", "propagateDecreases"}, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/LongArrayFIFOQueue;dequeueLong()J"))
    private long vanadium$dequeue(LongArrayFIFOQueue queue, Operation<Long> original) {
        return vanadium$up == null ? original.call(queue) : vanadium$queue(queue).remove();
    }

    @WrapOperation(method = {"propagateIncreases", "propagateDecreases", "hasLightWork"}, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/LongArrayFIFOQueue;isEmpty()Z"))
    private boolean vanadium$isEmpty(LongArrayFIFOQueue queue, Operation<Boolean> original) {
        return vanadium$up == null ? original.call(queue) : vanadium$queue(queue).isEmpty();
    }

    @ModifyConstant(method = "runLightUpdates", constant = @Constant(intValue = 512))
    private int vanadium$retainSmallBursts(int original) {
        return VanadiumCommon.config().engineFastLighting ? 2048 : original;
    }

    @Redirect(
        method = "runLightUpdates",
        at = @At(
            value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;iterator()Lit/unimi/dsi/fastutil/longs/LongIterator;"
        )
    )
    private LongIterator vanadium$skipEmptyBlockNodesIterator(LongOpenHashSet set) {
        return set.isEmpty() ? LongIterators.EMPTY_ITERATOR : set.iterator();
    }

    @Redirect(
        method = "runLightUpdates",
        at = @At(
            value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;clear()V"
        )
    )
    private void vanadium$skipEmptyBlockNodesClear(LongOpenHashSet set) {
        if (!set.isEmpty()) {
            set.clear();
        }
    }
}
