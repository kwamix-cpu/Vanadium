package com.gauntlet.mixin.client.engine;

import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(DeltaTracker.Timer.class)
public interface DeltaTrackerTimerAccessor {
    @Accessor("deltaTickResidual") float gauntlet$deltaTickResidual();
    @Accessor("lastMs") long gauntlet$lastMs();
    @Accessor("msPerTick") float gauntlet$msPerTick();
    @Accessor("paused") boolean gauntlet$paused();
}
