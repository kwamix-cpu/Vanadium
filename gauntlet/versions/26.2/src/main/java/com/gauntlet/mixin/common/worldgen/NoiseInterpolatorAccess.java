package com.gauntlet.mixin.common.worldgen;

import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(NoiseChunk.NoiseInterpolator.class)
public interface NoiseInterpolatorAccess {
	@Invoker("selectCellYZ") void gauntlet$selectCellYZ(int cellY, int cellZ);
	@Invoker("updateForY") void gauntlet$updateForY(double delta);
	@Invoker("updateForX") void gauntlet$updateForX(double delta);
	@Invoker("updateForZ") void gauntlet$updateForZ(double delta);
	@Invoker("swapSlices") void gauntlet$swapSlices();
}
