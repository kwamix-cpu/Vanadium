package com.vanadium.mixin.common.worldgen;

import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SamplerContext.CacheCell.class)
public interface SamplerContextCacheCellAccessor {
	@Accessor("buffer")
	ScopedDensityBuffer vanadium$getBuffer();

	@Accessor("buffer")
	void vanadium$setBuffer(ScopedDensityBuffer buffer);

	@Accessor("volume")
	void vanadium$setVolume(DensityVolume volume);
}
