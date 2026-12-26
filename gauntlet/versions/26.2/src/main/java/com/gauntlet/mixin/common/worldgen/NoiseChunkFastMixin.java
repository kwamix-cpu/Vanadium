package com.gauntlet.mixin.common.worldgen;

import com.gauntlet.engine.worldgen.ChunkDensityMapper;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseRouter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Caches {@link NoiseChunk}'s {@code interpolators} list as a flat array and caches the
 * {@code this::wrapNew} method reference so chunk noise fill never allocates {@code ArrayList$Itr}
 * objects or per-call {@code NoiseChunk$$Lambda} closures (~220 MB across worldgen).
 */
@Mixin(NoiseChunk.class)
abstract class NoiseChunkFastMixin {
	@Shadow @Final private List<NoiseChunk.NoiseInterpolator> interpolators;
	@Shadow @Final private Map<DensityFunction, DensityFunction> wrapped;
	@Shadow private int cellStartBlockX;
	@Shadow private int cellStartBlockY;
	@Shadow private int cellStartBlockZ;
	@Shadow private int inCellX;
	@Shadow private int inCellY;
	@Shadow private int inCellZ;
	@Shadow private long interpolationCounter;

	@Shadow
	private DensityFunction wrapNew(DensityFunction function) {
		throw new AssertionError();
	}

	@Unique private NoiseInterpolatorAccess[] gauntlet$interps;
	@Unique private final Function<DensityFunction, DensityFunction> gauntlet$wrapFn = this::wrapNew;

	@Redirect(method = "<init>", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/levelgen/NoiseRouter;mapAll(Lnet/minecraft/world/level/levelgen/DensityFunction$Visitor;)Lnet/minecraft/world/level/levelgen/NoiseRouter;"),
		require = 0)
	private NoiseRouter gauntlet$wrapRouter(NoiseRouter router, DensityFunction.Visitor wrap) {
		return new ChunkDensityMapper(wrap).map(router);
	}

	/**
	 * @author Gauntlet
	 * @reason Reuses a cached method-reference field instead of allocating a capturing lambda per wrap() call.
	 */
	@Overwrite
	protected DensityFunction wrap(DensityFunction function) {
		return this.wrapped.computeIfAbsent(function, this.gauntlet$wrapFn);
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void gauntlet$snapshotInterpolators(CallbackInfo ci) {
		gauntlet$refreshInterps();
	}

	@Unique
	private NoiseInterpolatorAccess[] gauntlet$interps() {
		NoiseInterpolatorAccess[] arr = this.gauntlet$interps;
		if (arr == null || arr.length != this.interpolators.size()) {
			arr = gauntlet$refreshInterps();
		}
		return arr;
	}

	@Unique
	private NoiseInterpolatorAccess[] gauntlet$refreshInterps() {
		List<NoiseChunk.NoiseInterpolator> list = this.interpolators;
		int n = list.size();
		NoiseInterpolatorAccess[] arr = new NoiseInterpolatorAccess[n];
		for (int i = 0; i < n; i++) {
			arr[i] = (NoiseInterpolatorAccess) (Object) list.get(i);
		}
		this.gauntlet$interps = arr;
		return arr;
	}

	/**
	 * @author Gauntlet
	 * @reason Flat array iteration avoids per-call ArrayList iterator overhead during chunk noise fill.
	 */
	@Overwrite
	public void updateForY(int y, double delta) {
		this.inCellY = y - this.cellStartBlockY;
		NoiseInterpolatorAccess[] arr = gauntlet$interps();
		for (int i = 0, n = arr.length; i < n; i++) {
			arr[i].gauntlet$updateForY(delta);
		}
	}

	/**
	 * @author Gauntlet
	 * @reason Flat array iteration avoids per-call ArrayList iterator overhead during chunk noise fill.
	 */
	@Overwrite
	public void updateForX(int x, double delta) {
		this.inCellX = x - this.cellStartBlockX;
		NoiseInterpolatorAccess[] arr = gauntlet$interps();
		for (int i = 0, n = arr.length; i < n; i++) {
			arr[i].gauntlet$updateForX(delta);
		}
	}

	/**
	 * @author Gauntlet
	 * @reason Flat array iteration eliminates 98,304 ArrayList$Itr loops per chunk.
	 */
	@Overwrite
	public void updateForZ(int z, double delta) {
		this.inCellZ = z - this.cellStartBlockZ;
		this.interpolationCounter++;
		NoiseInterpolatorAccess[] arr = gauntlet$interps();
		for (int i = 0, n = arr.length; i < n; i++) {
			arr[i].gauntlet$updateForZ(delta);
		}
	}

	/**
	 * @author Gauntlet
	 * @reason Flat array iteration avoids Consumer lambda dispatch per slice swap.
	 */
	@Overwrite
	public void swapSlices() {
		NoiseInterpolatorAccess[] arr = gauntlet$interps();
		for (int i = 0, n = arr.length; i < n; i++) {
			arr[i].gauntlet$swapSlices();
		}
	}
}
