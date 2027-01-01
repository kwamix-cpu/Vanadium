package com.vanadium.mixin.client.terrain;

import com.vanadium.mixin.common.PaletteIndexAccessor;
import com.vanadium.render.terrain.SectionCopyFastAccess;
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
import com.vanadium.core.terrain.SectionHints;
import com.vanadium.engine.common.SectionHintAccess;
import com.vanadium.render.terrain.RegionSnapshotCache;
import com.vanadium.render.terrain.SectionHintBuilder;
import com.google.common.collect.ImmutableMap;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Unwraps the immutable {@code PalettedContainer<BlockState>} snapshot once in
 * {@link SectionCopy}'s constructor so chunk-meshing threads read block states with zero
 * volatile {@code data} loads, zero {@code Strategy.getIndex} virtual dispatch, and zero
 * {@code ImmutableMap.get} overhead on sections without block entities.
 */
@Mixin(value = SectionCopy.class, priority = 500)
public abstract class SectionCopyFastMixin implements SectionCopyFastAccess {
	@Shadow @Final private Map<BlockPos, BlockEntity> blockEntities;
	@Shadow @Final private @Nullable PalettedContainer<BlockState> section;
	@Shadow @Final private boolean debug;

	@Unique private @Nullable BlockState vanadium$singleState;
	@Unique private @Nullable SimpleBitStorage vanadium$simpleStorage;
	@Unique private @Nullable BitStorage vanadium$otherStorage;
	@Unique private @Nullable LinearPalette<BlockState> vanadium$linearPalette;
	@Unique private @Nullable Palette<BlockState> vanadium$otherPalette;
	@Unique private boolean vanadium$hasBlockEntities;

	@SuppressWarnings("unchecked")
	@Inject(method = "<init>", at = @At("TAIL"))
	private void vanadium$unwrapImmutableSnapshot(LevelChunk chunk, int sectionIndex, CallbackInfo ci) {
		this.vanadium$hasBlockEntities = !this.blockEntities.isEmpty();
		if (this.debug) {
			return;
		}
		PalettedContainer<BlockState> container = this.section;
		if (container == null) {
			this.vanadium$singleState = Blocks.AIR.defaultBlockState();
			return;
		}
		if ((Object) container instanceof PaletteIndexAccessor<?> accessor) {
			PalettedContainer.Data<BlockState> data = ((PaletteIndexAccessor<BlockState>) accessor).vanadium$data();
			Palette<BlockState> pal = data.palette();
			BitStorage stor = data.storage();
			if (pal instanceof SingleValuePalette<BlockState> svp) {
				this.vanadium$singleState = svp.valueFor(0);
				return;
			}
			if (stor instanceof ZeroBitStorage) {
				this.vanadium$singleState = pal.valueFor(0);
				return;
			}
			if (stor instanceof SimpleBitStorage sbs) {
				this.vanadium$simpleStorage = sbs;
			} else {
				this.vanadium$otherStorage = stor;
			}
			if (pal instanceof LinearPalette<BlockState> lp) {
				this.vanadium$linearPalette = lp;
			} else {
				this.vanadium$otherPalette = pal;
			}
		}
	}

	@Override
	public BlockState vanadium$getBlockState(int x, int y, int z) {
		BlockState single = this.vanadium$singleState;
		if (single != null) {
			return single;
		}
		if (this.debug) {
			return vanadium$debugState(x, y, z);
		}
		int idx = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
		SimpleBitStorage sbs = this.vanadium$simpleStorage;
		int id;
		if (sbs != null) {
			id = sbs.get(idx);
		} else {
			BitStorage other = this.vanadium$otherStorage;
			if (other != null) {
				id = other.get(idx);
			} else {
				PalettedContainer<BlockState> c = this.section;
				return c == null ? Blocks.AIR.defaultBlockState() : c.get(x & 15, y & 15, z & 15);
			}
		}
		LinearPalette<BlockState> lp = this.vanadium$linearPalette;
		return lp != null ? lp.valueFor(id) : this.vanadium$otherPalette.valueFor(id);
	}

	/**
	 * @author Vanadium
	 * @reason Direct non-volatile palette &amp; bit-storage lookup on immutable section snapshots.
	 */
	@Overwrite
	public BlockState getBlockState(BlockPos pos) {
		BlockState single = this.vanadium$singleState;
		if (single != null) {
			return single;
		}
		return vanadium$getBlockState(pos.getX(), pos.getY(), pos.getZ());
	}

	/**
	 * @author Vanadium
	 * @reason Instant null return when the section snapshot has no block entities.
	 */
	@Overwrite
	public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
		return this.vanadium$hasBlockEntities ? this.blockEntities.get(pos) : null;
	}

	@Unique private SectionHints.Slot vanadium$slot;
	@Unique private long vanadium$revision, vanadium$generation;

	@Redirect(method = "<init>", at = @At(value = "INVOKE",
		target = "Lcom/google/common/collect/ImmutableMap;copyOf(Ljava/util/Map;)Lcom/google/common/collect/ImmutableMap;"))
	private ImmutableMap<BlockPos, BlockEntity> vanadium$copyEntities(Map<BlockPos, BlockEntity> entities,
			LevelChunk chunk, int index) {
		var sections = chunk.getSections();
		if (index >= 0 && index < sections.length && sections[index] instanceof SectionHintAccess access) {
			vanadium$slot = access.vanadium$hints(true);
			vanadium$revision = vanadium$slot.revision();
			vanadium$generation = SectionHintAccess.Generation.current;
		}
		return RegionSnapshotCache.copy(chunk, entities);
	}

	@Override
	public BlockState vanadium$uniformState() { return vanadium$singleState; }

	@Override
	public void vanadium$buildHints() {
		if (section != null) SectionHintBuilder.build(this, vanadium$slot, vanadium$revision, vanadium$generation);
	}

	@Unique
	private static BlockState vanadium$debugState(int x, int y, int z) {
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
