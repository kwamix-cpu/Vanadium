package com.vanadium.mixin.common;

import com.vanadium.engine.common.GameNames;
import com.vanadium.engine.common.LevelAccess;
import com.vanadium.VanadiumCommon;
import com.vanadium.engine.common.FastChunkLookup;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Eliminates per-call {@code MutableBlockPos}, {@code Direction.Plane.HORIZONTAL.iterator()},
 * {@code BlockPos.below()/above()}, double chunk-map lookups, and unnecessary {@code Vec3}
 * allocations inside {@link FlowingFluid#getFlow}, and replaces {@link FlowingFluid#getSpread}'s
 * per-direction neighbor {@code BlockPos} with per-frame thread-local scratch. Compatible with
 * both MC 26.2 ({@code BlockState.blocksMotion()}) and MC 26.3
 * ({@code BlockTags.BLOCKS_FLUID_FLOW}).
 */
@Mixin(value = FlowingFluid.class, priority = 500)
abstract class FlowingFluidFastMixin {
	@Shadow protected abstract boolean affectsFlow(FluidState state);
	@Shadow protected abstract boolean isSolidFace(BlockGetter level, BlockPos pos, Direction direction);

	@Unique
	private static final Direction[] VANADIUM$HORIZONTAL = {
		Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
	};

	/** {@code Vec3.normalize()}'s zero-length threshold, {@code (double) 1.0E-5F}, in MC 26.2 and 26.3. */
	@Unique
	private static final double VANADIUM$NORMALIZE_EPSILON = 9.999999747378752E-6;

	@Unique
	private static final ThreadLocal<BlockPos.MutableBlockPos> VANADIUM$POS =
		ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

	/**
	 * Dedicated scratch for {@code getSpread}'s loop neighbor, separate from {@link #VANADIUM$POS}:
	 * a mod overriding {@code canBeReplacedWith}/fluid interaction may call {@code getFlow}
	 * mid-spread, which mutates {@link #VANADIUM$POS} and must not alias the outer loop position.
	 * The same applies between spread frames themselves — such a callback can re-enter
	 * {@code getSpread} re-entrantly — so {@code vanadium$trackSpreadDepth} hands out one slot
	 * per active spread frame instead of a single shared position.
	 */
	@Unique
	private static final ThreadLocal<FlowingFluidFastMixin.SpreadScratch> VANADIUM$SPREAD_SCRATCH =
		ThreadLocal.withInitial(SpreadScratch::new);

	/** Per-thread spread frame depth and the neighbor scratch slots handed out one per frame. */
	@Unique
	private static final class SpreadScratch {
		private final BlockPos.MutableBlockPos[] slots = {
			new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos(),
			new BlockPos.MutableBlockPos(), new BlockPos.MutableBlockPos()
		};
		private int depth;
	}

	@Unique
	@SuppressWarnings("unchecked")
	private static final @Nullable TagKey<Block> VANADIUM$BLOCKS_FLUID_FLOW_TAG = vanadium$resolveFluidFlowTag();

	@Unique
	private static final @Nullable MethodHandle VANADIUM$BLOCKS_MOTION =
		VANADIUM$BLOCKS_FLUID_FLOW_TAG == null ? vanadium$resolveBlocksMotion() : null;

	@Unique
	@SuppressWarnings("unchecked")
	private static @Nullable TagKey<Block> vanadium$resolveFluidFlowTag() {
		try {
			Object val = BlockTags.class.getField("BLOCKS_FLUID_FLOW").get(null);
			return val instanceof TagKey<?> tk ? (TagKey<Block>) tk : null;
		} catch (Throwable ignored) {
			return null;
		}
	}

	@Unique
	private static @Nullable MethodHandle vanadium$resolveBlocksMotion() {
		try {
			return MethodHandles.publicLookup().findVirtual(
				BlockBehaviour.BlockStateBase.class,
				GameNames.member("blocksMotion"),
				MethodType.methodType(boolean.class)
			);
		} catch (Throwable ignored) {
			return null;
		}
	}

	@Unique
	private static boolean vanadium$blocksFluidFlow(BlockState state) {
		if (state.isAir()) {
			return false;
		}
		if (VANADIUM$BLOCKS_FLUID_FLOW_TAG != null) {
			return state.is(VANADIUM$BLOCKS_FLUID_FLOW_TAG);
		}
		MethodHandle mh = VANADIUM$BLOCKS_MOTION;
		if (mh != null) {
			try {
				return (boolean) mh.invokeExact((BlockBehaviour.BlockStateBase) state);
			} catch (Throwable ignored) {
				return true;
			}
		}
		return true;
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates per-call {@code CallbackInfoReturnable}, {@code MutableBlockPos},
	 *         {@code Direction.Plane.HORIZONTAL.iterator()}, and double chunk lookups inside
	 *         {@link FlowingFluid#getFlow} (~3.5 MB/6 s saved in terrain vistas).
	 */
	@Overwrite
	public Vec3 getFlow(BlockGetter level, BlockPos pos, FluidState fluidState) {
		int bx = pos.getX();
		int by = pos.getY();
		int bz = pos.getZ();
		float selfHeight = fluidState.getOwnHeight();
		double fx = 0.0;
		double fz = 0.0;

		Level world = (level instanceof Level lvl && !LevelAccess.isDebug(lvl)) ? lvl : null;
		int baseCx = bx >> 4;
		int baseCz = bz >> 4;
		LevelChunk baseChunk = null;
		LevelChunkSection[] baseSections = null;
		int minY = 0;
		int maxY = 0;
		int minSecY = 0;
		if (world != null) {
			minY = world.getMinY();
			maxY = world.getMaxY();
			minSecY = minY >> 4;
			LevelChunk lc = world instanceof FastChunkLookup fast
				? fast.vanadium$getLoadedChunk(baseCx, baseCz)
				: (world.getChunk(baseCx, baseCz, ChunkStatus.FULL, false) instanceof LevelChunk c ? c : null);
			if (lc != null) {
				baseChunk = lc;
				baseSections = lc.getSections();
			}
		}

		BlockPos.MutableBlockPos mpos = VANADIUM$POS.get();
		for (int i = 0; i < 4; i++) {
			Direction dir = VANADIUM$HORIZONTAL[i];
			int nx = bx + dir.getStepX();
			int nz = bz + dir.getStepZ();
			BlockState neighborState = vanadium$blockState(level, baseChunk, baseSections, baseCx, baseCz, minY, maxY, minSecY, nx, by, nz, mpos);
			FluidState neighborFluid = neighborState.getFluidState();
			if (!this.affectsFlow(neighborFluid)) {
				continue;
			}
			float nh = neighborFluid.getOwnHeight();
			float diff = 0.0f;
			if (nh == 0.0f) {
				if (!vanadium$blocksFluidFlow(neighborState)) {
					BlockState belowState = vanadium$blockState(level, baseChunk, baseSections, baseCx, baseCz, minY, maxY, minSecY, nx, by - 1, nz, mpos);
					FluidState belowFluid = belowState.getFluidState();
					if (this.affectsFlow(belowFluid)) {
						nh = belowFluid.getOwnHeight();
						if (nh > 0.0f) {
							diff = selfHeight - (nh - 0.8888889f);
						}
					}
				}
			} else if (nh > 0.0f) {
				diff = selfHeight - nh;
			}
			if (diff != 0.0f) {
				fx += dir.getStepX() * diff;
				fz += dir.getStepZ() * diff;
			}
		}

		boolean falling = LevelAccess.isFalling(fluidState);
		double fy = 0.0;
		if (falling) {
			for (int i = 0; i < 4; i++) {
				Direction dir = VANADIUM$HORIZONTAL[i];
				int nx = bx + dir.getStepX();
				int nz = bz + dir.getStepZ();
				mpos.set(nx, by, nz);
				boolean solid = this.isSolidFace(level, mpos, dir);
				if (!solid) {
					mpos.set(nx, by + 1, nz);
					solid = this.isSolidFace(level, mpos, dir);
				}
				if (solid) {
					double len = Math.sqrt(fx * fx + fz * fz);
					if (len < VANADIUM$NORMALIZE_EPSILON) {
						fx = 0.0;
						fz = 0.0;
					} else {
						fx /= len;
						fz /= len;
					}
					fy = -6.0;
					break;
				}
			}
		}

		// Exact Vec3.normalize(): same threshold and per-component division as vanilla.
		double len = Math.sqrt(fx * fx + fy * fy + fz * fz);
		if (len < VANADIUM$NORMALIZE_EPSILON) {
			return Vec3.ZERO;
		}
		return new Vec3(fx / len, fy / len, fz / len);
	}

	/**
	 * Tracks nested {@code getSpread} invocations per thread (try/finally, so a callback that
	 * throws cannot leak a frame) so {@link #vanadium$reuseSpreadNeighbor} can hand out one
	 * scratch slot per active spread frame. A mod callback inside the spread loop can re-enter
	 * {@code getSpread} re-entrantly; without depth tracking the nested loop would clobber the
	 * outer frame's neighbor position mid-iteration.
	 */
	@WrapMethod(method = "getSpread")
	private Map<Direction, FluidState> vanadium$trackSpreadDepth(
		ServerLevel level,
		BlockPos pos,
		BlockState state,
		Operation<Map<Direction, FluidState>> original
	) {
		if (!VanadiumCommon.config().engineFastChunkLookup) {
			return original.call(level, pos, state);
		}
		SpreadScratch scratch = VANADIUM$SPREAD_SCRATCH.get();
		int depth = scratch.depth++;
		try {
			return original.call(level, pos, state);
		} finally {
			scratch.depth = depth;
		}
	}

	/**
	 * Reuses one thread-local {@code MutableBlockPos} per active {@code getSpread} frame for its
	 * four neighbor positions (byte-for-byte the same coordinates vanilla's
	 * {@code pos.relative(dir)} produces). Every consumer inside the loop
	 * ({@code canMaybePassThrough}, {@code getNewLiquid}, {@code canHoldSpecificFluid},
	 * {@code SpreadContext.getBlockState/isHole}, {@code getSlopeDistance},
	 * {@code canBeReplacedWith}) reads the position synchronously and never retains the
	 * reference — {@code SpreadContext} caches by relative-offset shorts, and the spread map is
	 * keyed by {@code Direction} — so the scratch cannot alias into a later iteration.
	 * Vanilla's own {@code getNewLiquid} already does exactly this internally.
	 */
	@WrapOperation(
		method = "getSpread",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/core/BlockPos;relative(Lnet/minecraft/core/Direction;)Lnet/minecraft/core/BlockPos;"
		)
	)
	private BlockPos vanadium$reuseSpreadNeighbor(BlockPos pos, Direction dir, Operation<BlockPos> original) {
		if (!VanadiumCommon.config().engineFastChunkLookup) {
			return original.call(pos, dir);
		}
		SpreadScratch scratch = VANADIUM$SPREAD_SCRATCH.get();
		int frame = scratch.depth - 1;
		BlockPos.MutableBlockPos[] slots = scratch.slots;
		// One slot per active spread frame; untracked or deeper-than-slot re-entry (pathological
		// mod recursion beyond 4 levels, or a config flip mid-spread) falls back to vanilla's
		// fresh allocation rather than aliasing a live frame's position.
		if (frame < 0 || frame >= slots.length) {
			return original.call(pos, dir);
		}
		return slots[frame].setWithOffset(pos, dir);
	}

	@Unique
	private static BlockState vanadium$blockState(
		BlockGetter level,
		LevelChunk baseChunk,
		LevelChunkSection[] baseSections,
		int baseCx,
		int baseCz,
		int minY,
		int maxY,
		int minSecY,
		int x,
		int y,
		int z,
		BlockPos.MutableBlockPos mpos
	) {
		// maxY is inclusive (LevelHeightAccessor#getMaxY = min + height - 1): the old `y < maxY`
		// bound fell every top-of-world cell back to level.getBlockState.
		if (baseChunk != null && (x >> 4) == baseCx && (z >> 4) == baseCz && y >= minY && y <= maxY) {
			int secIdx = (y >> 4) - minSecY;
			if (secIdx >= 0 && secIdx < baseSections.length) {
				LevelChunkSection sec = baseSections[secIdx];
				return (sec == null || sec.hasOnlyAir())
					? Blocks.AIR.defaultBlockState()
					: sec.getBlockState(x & 15, y & 15, z & 15);
			}
		}
		mpos.set(x, y, z);
		return level.getBlockState(mpos);
	}
}
