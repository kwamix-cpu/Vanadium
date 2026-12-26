package com.gauntlet.mixin.client.terrain;

import com.gauntlet.mixin.common.PaletteIndexAccessor;
import com.gauntlet.render.terrain.SectionCopyFastAccess;
import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.core.BlockPos;
import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LinearPalette;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.SingleValuePalette;
import net.minecraft.world.level.levelgen.DebugLevelSource;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import com.gauntlet.core.terrain.SectionHints;
import com.gauntlet.engine.common.SectionHintAccess;
import com.gauntlet.render.terrain.RegionSnapshotCache;
import com.gauntlet.render.terrain.SectionHintBuilder;
import com.google.common.collect.ImmutableMap;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Unwraps the immutable {@code PalettedContainer<BlockState>} snapshot once in
 * {@link SectionCopy}'s constructor so chunk-meshing threads read block states with zero
 * volatile {@code data} loads, zero {@code Strategy.getIndex} virtual dispatch, and zero
 * {@code ImmutableMap.get} overhead on sections without block entities.
 */
@Mixin(SectionCopy.class)
public abstract class SectionCopyFastMixin implements SectionCopyFastAccess {
	@Shadow @Final private Map<BlockPos, BlockEntity> blockEntities;
	@Shadow @Final private @Nullable PalettedContainer<BlockState> section;
	@Shadow @Final private boolean debug;

	@Unique private @Nullable BlockState gauntlet$singleState;
	@Unique private @Nullable SimpleBitStorage gauntlet$simpleStorage;
	@Unique private @Nullable BitStorage gauntlet$otherStorage;
	@Unique private @Nullable LinearPalette<BlockState> gauntlet$linearPalette;
	@Unique private @Nullable Palette<BlockState> gauntlet$otherPalette;
	@Unique private boolean gauntlet$hasBlockEntities;

	@SuppressWarnings("unchecked")
	@Inject(method = "<init>", at = @At("TAIL"))
	private void gauntlet$unwrapImmutableSnapshot(LevelChunk chunk, int sectionIndex, CallbackInfo ci) {
		this.gauntlet$hasBlockEntities = !this.blockEntities.isEmpty();
		if (this.debug) {
			return;
		}
		PalettedContainer<BlockState> container = this.section;
		if (container == null) {
			this.gauntlet$singleState = Blocks.AIR.defaultBlockState();
			return;
		}
		if ((Object) container instanceof PaletteIndexAccessor<?> accessor) {
			PalettedContainer.Data<BlockState> data = ((PaletteIndexAccessor<BlockState>) accessor).gauntlet$data();
			Palette<BlockState> pal = data.palette();
			BitStorage stor = data.storage();
			if (pal instanceof SingleValuePalette<BlockState> svp) {
				this.gauntlet$singleState = svp.valueFor(0);
				return;
			}
			if (stor instanceof ZeroBitStorage) {
				this.gauntlet$singleState = pal.valueFor(0);
				return;
			}
			if (stor instanceof SimpleBitStorage sbs) {
				this.gauntlet$simpleStorage = sbs;
			} else {
				this.gauntlet$otherStorage = stor;
			}
			if (pal instanceof LinearPalette<BlockState> lp) {
				this.gauntlet$linearPalette = lp;
			} else {
				this.gauntlet$otherPalette = pal;
			}
		}
	}

	@Override
	public BlockState gauntlet$getBlockState(int x, int y, int z) {
		BlockState single = this.gauntlet$singleState;
		if (single != null) {
			return single;
		}
		if (this.debug) {
			return gauntlet$debugState(x, y, z);
		}
		int idx = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
		SimpleBitStorage sbs = this.gauntlet$simpleStorage;
		int id;
		if (sbs != null) {
			id = sbs.get(idx);
		} else {
			BitStorage other = this.gauntlet$otherStorage;
			if (other != null) {
				id = other.get(idx);
			} else {
				PalettedContainer<BlockState> c = this.section;
				return c == null ? Blocks.AIR.defaultBlockState() : c.get(x & 15, y & 15, z & 15);
			}
		}
		LinearPalette<BlockState> lp = this.gauntlet$linearPalette;
		return lp != null ? lp.valueFor(id) : this.gauntlet$otherPalette.valueFor(id);
	}

	/**
	 * @author Gauntlet
	 * @reason Direct non-volatile palette &amp; bit-storage lookup on immutable section snapshots.
	 */
	@Overwrite
	public BlockState getBlockState(BlockPos pos) {
		BlockState single = this.gauntlet$singleState;
		if (single != null) {
			return single;
		}
		return gauntlet$getBlockState(pos.getX(), pos.getY(), pos.getZ());
	}

	/**
	 * @author Gauntlet
	 * @reason Instant null return when the section snapshot has no block entities.
	 */
	@Overwrite
	public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
		return this.gauntlet$hasBlockEntities ? this.blockEntities.get(pos) : null;
	}

	@Unique private SectionHints.Slot gauntlet$slot;
	@Unique private long gauntlet$revision, gauntlet$generation;

	@Redirect(method = "<init>", at = @At(value = "INVOKE",
		target = "Lcom/google/common/collect/ImmutableMap;copyOf(Ljava/util/Map;)Lcom/google/common/collect/ImmutableMap;"))
	private ImmutableMap<BlockPos, BlockEntity> gauntlet$copyEntities(Map<BlockPos, BlockEntity> entities,
			LevelChunk chunk, int index) {
		var sections = chunk.getSections();
		if (index >= 0 && index < sections.length && sections[index] instanceof SectionHintAccess access) {
			gauntlet$slot = access.gauntlet$hints(true);
			gauntlet$revision = gauntlet$slot.revision();
			gauntlet$generation = SectionHintAccess.Generation.current;
		}
		return RegionSnapshotCache.copy(chunk, entities);
	}

	@Override
	public BlockState gauntlet$uniformState() { return gauntlet$singleState; }

	@Override
	public void gauntlet$buildHints() {
		if (section != null) SectionHintBuilder.build(this, gauntlet$slot, gauntlet$revision, gauntlet$generation);
	}

	@Unique
	private static BlockState gauntlet$debugState(int x, int y, int z) {
		BlockState state = null;
		if (y == 60) {
			state = Blocks.BARRIER.defaultBlockState();
		}
		if (y == 70) {
			state = DebugLevelSource.getBlockStateFor(x, z);
		}
		return state == null ? Blocks.AIR.defaultBlockState() : state;
	}
}
