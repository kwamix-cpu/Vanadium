package com.vanadium.mixin.common;

import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Level.class)
public interface LevelRandValueAccess {
	@Accessor("randValue") int vanadium$getRandValue();
	@Accessor("randValue") void vanadium$setRandValue(int value);
}
