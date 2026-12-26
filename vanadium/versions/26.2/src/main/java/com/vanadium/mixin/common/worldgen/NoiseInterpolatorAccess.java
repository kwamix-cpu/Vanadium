package com.vanadium.mixin.common.worldgen;

import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(NoiseChunk.NoiseInterpolator.class)
public interface NoiseInterpolatorAccess {
	@Invoker("selectCellYZ") void vanadium$selectCellYZ(int cellY, int cellZ);
	@Invoker("updateForY") void vanadium$updateForY(double delta);
	@Invoker("updateForX") void vanadium$updateForX(double delta);
	@Invoker("updateForZ") void vanadium$updateForZ(double delta);
	@Invoker("swapSlices") void vanadium$swapSlices();
}
