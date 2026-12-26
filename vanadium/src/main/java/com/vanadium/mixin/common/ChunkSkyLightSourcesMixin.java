package com.vanadium.mixin.common;

import com.vanadium.VanadiumCommon;
import com.vanadium.engine.chunk.SkyLightColumn;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.lighting.ChunkSkyLightSources;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ChunkSkyLightSources.class)
abstract class ChunkSkyLightSourcesMixin {
	@Shadow @Final private int minY;
	@Shadow @Final private BitStorage heightmap;
	@Shadow private static boolean isEdgeOccluded(BlockState upper, BlockState lower) {
		throw new AssertionError();
	}

	@Unique
	private static long[] vanadium$packedRows(LevelChunkSection section) {
		var states = section.getStates();
		if (section.getClass() == LevelChunkSection.class && states.getClass() == PalettedContainer.class
				&& states instanceof PaletteIndexAccessor<?> access
				&& access.vanadium$data().storage() instanceof SimpleBitStorage storage
				&& storage.getBits() == 4 && storage.getSize() == 4096) {
			return storage.getRaw();
		}
		return null;
	}

	@WrapMethod(method = "fillFrom")
	private void vanadium$scanColumns(ChunkAccess chunk, Operation<Void> original) {
		if (VanadiumCommon.config().engineFastLighting) {
			SkyLightColumn.fill(chunk, minY, heightmap, ChunkSkyLightSourcesMixin::isEdgeOccluded,
				ChunkSkyLightSourcesMixin::vanadium$packedRows);
		} else {
			original.call(chunk);
		}
	}
}
