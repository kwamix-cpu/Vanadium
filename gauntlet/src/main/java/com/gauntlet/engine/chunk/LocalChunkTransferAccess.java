package com.gauntlet.engine.chunk;

import net.minecraft.core.Registry;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.jspecify.annotations.Nullable;

/** Internal bridges shared by common and versioned consumers. */
public interface LocalChunkTransferAccess {
	@Nullable LocalChunkSnapshot gauntlet$snapshot();
	byte[] gauntlet$bytes();

	interface Packet {
		ClientboundLevelChunkPacketData gauntlet$chunkData();
	}

	interface Listener {
		Connection gauntlet$connection();
	}

	interface Section {
		void gauntlet$importSection(LevelChunkSection source, LevelChunk target, @Nullable Registry<Biome> clientBiomes, boolean sameBiomes);
	}

	interface Palette {
		void gauntlet$importStates(PalettedContainer<?> source);

		@Nullable Object gauntlet$singleValue();

		PalettedContainer<?> gauntlet$createSingle(Object value);
	}
}
