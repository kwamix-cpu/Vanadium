package com.gauntlet.mixin.client.terrain;

import com.gauntlet.mixin.ClientMixinIntrospection;
import com.gauntlet.render.terrain.FluidSurface;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Eliminates all 24 temporary {@link BlockPos} allocations per fluid block in {@link FluidRenderer}
 * ({@code tesselate}, {@code getHeight}, and {@code getLightCoords}) using two non-aliasing
 * per-thread {@link BlockPos.MutableBlockPos} scratch instances without {@code @WrapOperation}
 * {@code Object[]} bridges or {@code @Local} {@code LocalRefImpl} allocations.
 */
@Mixin(FluidRenderer.class)
public abstract class FluidRendererNeighborPosMixin {
	@Unique
	private static final class GauntletFluidPosScratch {
		final BlockPos.MutableBlockPos tesselatePos = new BlockPos.MutableBlockPos();
		final BlockPos.MutableBlockPos helperPos = new BlockPos.MutableBlockPos();
		boolean cleanRegion;
		boolean vanillaFluid;
	}

	@Unique
	private static final ThreadLocal<GauntletFluidPosScratch> GAUNTLET_SCRATCH =
		ThreadLocal.withInitial(GauntletFluidPosScratch::new);
	@Unique
	private static final boolean GAUNTLET_CLEAN_SECTION_READS =
		!ClientMixinIntrospection.hasForeignMixins(RenderSectionRegion.class)
			&& !ClientMixinIntrospection.hasForeignMixins(SectionCopy.class);
	@Unique
	private static final boolean GAUNTLET_CLEAN_SURFACE = GAUNTLET_CLEAN_SECTION_READS
		&& !ClientMixinIntrospection.hasForeignMixins(FluidRenderer.class)
		&& !ClientMixinIntrospection.hasForeignMixins(FluidState.class);

	@Shadow
	private float calculateAverageHeight(BlockAndTintGetter level, Fluid type, float center, float first,
										 float second, BlockPos diagonal) {
		throw new AssertionError();
	}

	@Shadow
	private float getHeight(BlockAndTintGetter level, Fluid type, BlockPos pos) {
		throw new AssertionError();
	}

	@Redirect(
		method = "tesselate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/FluidRenderer;calculateAverageHeight(Lnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/world/level/material/Fluid;FFFLnet/minecraft/core/BlockPos;)F"),
		require = 4, allow = 4
	)
	private float gauntlet$cornerHeight(FluidRenderer renderer, BlockAndTintGetter level, Fluid type, float center,
									   float first, float second, BlockPos diagonal) {
		if (!GAUNTLET_CLEAN_SURFACE || level.getClass() != RenderSectionRegion.class || !GAUNTLET_SCRATCH.get().vanillaFluid) {
			return calculateAverageHeight(level, type, center, first, second, diagonal);
		}
		if (first >= 1f || second >= 1f) return 1f;
		float height = first > 0f || second > 0f ? getHeight(level, type, diagonal) : -1f;
		return FluidSurface.cornerHeight(center, first, second, height);
	}

	@Redirect(
		method = "tesselate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/FluidState;shouldRenderBackwardUpFace(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Z"),
		require = 1, allow = 1
	)
	private boolean gauntlet$renderUnderside(FluidState state, BlockGetter level, BlockPos above) {
		GauntletFluidPosScratch scratch = GAUNTLET_SCRATCH.get();
		if (!GAUNTLET_CLEAN_SURFACE || level.getClass() != RenderSectionRegion.class
				|| !scratch.vanillaFluid || !gauntlet$isPlainPos(above)) {
			return state.shouldRenderBackwardUpFace(level, above);
		}
		return FluidSurface.renderUnderside(level, state.getType(), above, scratch.helperPos);
	}

	@Unique
	private static boolean gauntlet$isPlainPos(BlockPos pos) {
		Class<?> c = pos.getClass();
		return c == BlockPos.class || c == BlockPos.MutableBlockPos.class;
	}

	@ModifyVariable(method = "tesselate", at = @At("HEAD"), argsOnly = true)
	private BlockAndTintGetter gauntlet$recordRegionClean(BlockAndTintGetter level) {
		GAUNTLET_SCRATCH.get().cleanRegion =
			GAUNTLET_CLEAN_SECTION_READS && level != null && level.getClass() == RenderSectionRegion.class;
		return level;
	}

	@ModifyVariable(method = "tesselate", at = @At("HEAD"), argsOnly = true)
	private FluidState gauntlet$recordVanillaFluid(FluidState fluidState) {
		boolean vanilla = false;
		if (fluidState != null) {
			Object type = fluidState.getType();
			vanilla = type == Fluids.WATER || type == Fluids.FLOWING_WATER
				|| type == Fluids.LAVA || type == Fluids.FLOWING_LAVA;
		}
		GAUNTLET_SCRATCH.get().vanillaFluid = vanilla;
		return fluidState;
	}

	@Redirect(
		method = "tesselate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;relative(Lnet/minecraft/core/Direction;)Lnet/minecraft/core/BlockPos;"),
		require = 14,
		allow = 14
	)
	private BlockPos gauntlet$tesselateRelative(BlockPos pos, Direction direction) {
		GauntletFluidPosScratch scratch = GAUNTLET_SCRATCH.get();
		if (scratch.cleanRegion && gauntlet$isPlainPos(pos)) {
			return scratch.tesselatePos.set(
				pos.getX() + direction.getStepX(),
				pos.getY() + direction.getStepY(),
				pos.getZ() + direction.getStepZ());
		}
		return pos.relative(direction);
	}

	@Redirect(
		method = "tesselate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;north()Lnet/minecraft/core/BlockPos;"),
		require = 1,
		allow = 1
	)
	private BlockPos gauntlet$tesselateNorth(BlockPos pos) {
		GauntletFluidPosScratch scratch = GAUNTLET_SCRATCH.get();
		if (scratch.cleanRegion && gauntlet$isPlainPos(pos)) {
			return scratch.tesselatePos.set(pos.getX(), pos.getY(), pos.getZ() - 1);
		}
		return pos.north();
	}

	@Redirect(
		method = "tesselate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;south()Lnet/minecraft/core/BlockPos;"),
		require = 1,
		allow = 1
	)
	private BlockPos gauntlet$tesselateSouth(BlockPos pos) {
		GauntletFluidPosScratch scratch = GAUNTLET_SCRATCH.get();
		if (scratch.cleanRegion && gauntlet$isPlainPos(pos)) {
			return scratch.tesselatePos.set(pos.getX(), pos.getY(), pos.getZ() + 1);
		}
		return pos.south();
	}

	@Redirect(
		method = "tesselate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;east()Lnet/minecraft/core/BlockPos;"),
		require = 1,
		allow = 1
	)
	private BlockPos gauntlet$tesselateEast(BlockPos pos) {
		GauntletFluidPosScratch scratch = GAUNTLET_SCRATCH.get();
		if (scratch.cleanRegion && gauntlet$isPlainPos(pos)) {
			return scratch.tesselatePos.set(pos.getX() + 1, pos.getY(), pos.getZ());
		}
		return pos.east();
	}

	@Redirect(
		method = "tesselate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;west()Lnet/minecraft/core/BlockPos;"),
		require = 1,
		allow = 1
	)
	private BlockPos gauntlet$tesselateWest(BlockPos pos) {
		GauntletFluidPosScratch scratch = GAUNTLET_SCRATCH.get();
		if (scratch.cleanRegion && gauntlet$isPlainPos(pos)) {
			return scratch.tesselatePos.set(pos.getX() - 1, pos.getY(), pos.getZ());
		}
		return pos.west();
	}

	@Redirect(
		method = "tesselate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;above()Lnet/minecraft/core/BlockPos;"),
		require = 1,
		allow = 1
	)
	private BlockPos gauntlet$tesselateAbove(BlockPos pos) {
		GauntletFluidPosScratch scratch = GAUNTLET_SCRATCH.get();
		if (scratch.cleanRegion && scratch.vanillaFluid && gauntlet$isPlainPos(pos)) {
			return scratch.tesselatePos.set(pos.getX(), pos.getY() + 1, pos.getZ());
		}
		return pos.above();
	}

	@Redirect(
		method = "tesselate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;below()Lnet/minecraft/core/BlockPos;"),
		require = 1,
		allow = 1
	)
	private BlockPos gauntlet$tesselateBelow(BlockPos pos) {
		GauntletFluidPosScratch scratch = GAUNTLET_SCRATCH.get();
		if (scratch.cleanRegion && gauntlet$isPlainPos(pos)) {
			return scratch.tesselatePos.set(pos.getX(), pos.getY() - 1, pos.getZ());
		}
		return pos.below();
	}

	@Redirect(
		method = "getHeight(Lnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/world/level/material/Fluid;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)F",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;above()Lnet/minecraft/core/BlockPos;"),
		require = 1,
		allow = 1
	)
	private BlockPos gauntlet$getHeightAbove(BlockPos pos) {
		GauntletFluidPosScratch scratch = GAUNTLET_SCRATCH.get();
		if (scratch.cleanRegion && gauntlet$isPlainPos(pos)) {
			return scratch.helperPos.set(pos.getX(), pos.getY() + 1, pos.getZ());
		}
		return pos.above();
	}

	@Redirect(
		method = "getLightCoords",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;above()Lnet/minecraft/core/BlockPos;"),
		require = 1,
		allow = 1
	)
	private BlockPos gauntlet$getLightCoordsAbove(BlockPos pos) {
		GauntletFluidPosScratch scratch = GAUNTLET_SCRATCH.get();
		if (scratch.cleanRegion && gauntlet$isPlainPos(pos)) {
			return scratch.helperPos.set(pos.getX(), pos.getY() + 1, pos.getZ());
		}
		return pos.above();
	}
}
