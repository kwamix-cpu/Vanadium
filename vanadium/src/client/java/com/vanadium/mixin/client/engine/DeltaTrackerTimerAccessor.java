package com.vanadium.mixin.client.engine;

import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(DeltaTracker.Timer.class)
public interface DeltaTrackerTimerAccessor {
    @Accessor("deltaTickResidual") float vanadium$deltaTickResidual();
    @Accessor("lastMs") long vanadium$lastMs();
    @Accessor("msPerTick") float vanadium$msPerTick();
    @Accessor("paused") boolean vanadium$paused();
}
