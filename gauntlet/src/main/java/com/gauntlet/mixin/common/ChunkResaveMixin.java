package com.gauntlet.mixin.common;

import com.gauntlet.engine.chunk.ChunkResave;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.shorts.ShortList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Map;

/** Leaves chunks that were only read alone, see {@link ChunkResave}. */
@Mixin(SerializableChunkData.class)
abstract class ChunkResaveMixin implements ChunkResave.Source {
	@Shadow @Final private ChunkPos chunkPos;
	@Shadow @Final private ChunkStatus chunkStatus;
	@Shadow @Final private UpgradeData upgradeData;
	@Shadow @Final private Map<Heightmap.Types, long[]> heightmaps;
	@Shadow @Final private ShortList[] postProcessingSections;
	@Shadow @Final private boolean lightCorrect;
	@Shadow @Final private List<CompoundTag> entities;

	@Unique private boolean gauntlet$upgraded;

	@Override
	public void gauntlet$setUpgraded(boolean upgraded) {
		gauntlet$upgraded = upgraded;
	}

	@Inject(method = "parse", at = @At("RETURN"))
	private static void gauntlet$rememberUpgrade(LevelHeightAccessor height, PalettedContainerFactory factory, CompoundTag tag,
			CallbackInfoReturnable<SerializableChunkData> cir) {
		if (tag.contains(ChunkResave.UPGRADED) && (Object) cir.getReturnValue() instanceof ChunkResave.Source data) {
			data.gauntlet$setUpgraded(true);
		}
	}

	/** Only undoes the mark these calls set, so one set by the game or another mod for a real change stays. */
	@WrapOperation(method = "read", at = {
		@At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkAccess;setAllStarts(Ljava/util/Map;)V"),
		@At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkAccess;setAllReferences(Ljava/util/Map;)V")
	})
	private void gauntlet$readingStructuresChangesNothing(ChunkAccess chunk, Map<?, ?> structures, Operation<Void> original,
			@Local(argsOnly = true) ChunkPos pos) {
		boolean unsaved = chunk.isUnsaved();
		original.call(chunk, structures);
		if (!unsaved) gauntlet$unmark(chunk, pos);
	}

	@WrapOperation(method = "read",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/ChunkAccess;setLightCorrect(Z)V"))
	private void gauntlet$readingLightChangesNothing(ChunkAccess chunk, boolean correct, Operation<Void> original,
			@Local(argsOnly = true) ChunkPos pos) {
		boolean unsaved = chunk.isUnsaved();
		original.call(chunk, correct);
		if (!unsaved) gauntlet$unmark(chunk, pos);
	}

	@Unique
	private void gauntlet$unmark(ChunkAccess chunk, ChunkPos pos) {
		if (chunk instanceof LevelChunk && (Object) chunk instanceof ChunkResave.Chunk
				&& ChunkResave.upToDate(gauntlet$upgraded, chunkPos.equals(pos), lightCorrect, upgradeData.isEmpty(),
					entities.isEmpty(), heightmaps.keySet().containsAll(chunkStatus.heightmapsAfter()), postProcessingSections)) {
			chunk.tryMarkSaved();
			((ChunkResave.Chunk) chunk).gauntlet$skippedSave();
		}
	}
}
