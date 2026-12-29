package com.vanadium.mixin.common.worldgen;

import com.vanadium.engine.worldgen.MaterialRuleBufferPool;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;
import net.minecraft.world.level.levelgen.material.MaterialRuleContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces unpooled per-chunk {@link DensityBuffer#createUnpooled(int)} allocations inside
 * {@link MaterialRuleContext} (~819 MB / 26s during chunk flight) with a per-thread
 * {@link MaterialRuleBufferPool} that periodically runs garbage collection and trims idle workers.
 */
@Mixin(MaterialRuleContext.class)
abstract class MaterialRuleContextPoolMixin {
	@Unique
	private static final int VANADIUM$MAX_POOLED_FLOATS = 131_072;

	@Inject(method = "<init>", at = @At("HEAD"))
	private static void vanadium$recyclePreviousSurfaceBuffers(CallbackInfo ci) {
		MaterialRuleBufferPool.onContextInit();
	}

	@WrapOperation(
		method = {"getDensitiesInChunk", "getMinSurfaceLevel"},
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/level/levelgen/densityfunction/DensityBuffer;createUnpooled(I)Lnet/minecraft/world/level/levelgen/densityfunction/DensityBuffer;"
		)
	)
	private DensityBuffer vanadium$acquirePooledSurfaceBuffer(int size, Operation<DensityBuffer> original) {
		if (size <= 0 || size > VANADIUM$MAX_POOLED_FLOATS) {
			return original.call(size);
		}
		ScopedDensityBuffer buf = MaterialRuleBufferPool.acquire(size);
		return buf != null ? buf : original.call(size);
	}
}
