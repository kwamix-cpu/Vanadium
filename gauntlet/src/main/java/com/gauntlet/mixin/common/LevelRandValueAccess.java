package com.gauntlet.mixin.common;

import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Level.class)
public interface LevelRandValueAccess {
	@Accessor("randValue") int gauntlet$getRandValue();
	@Accessor("randValue") void gauntlet$setRandValue(int value);
}
