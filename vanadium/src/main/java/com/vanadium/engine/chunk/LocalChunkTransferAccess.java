package com.vanadium.engine.chunk;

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
	@Nullable LocalChunkSnapshot vanadium$snapshot();
	byte[] vanadium$bytes();

	interface Packet {
		ClientboundLevelChunkPacketData vanadium$chunkData();
	}

	interface Listener {
		Connection vanadium$connection();
	}

	interface Section {
		void vanadium$importSection(LevelChunkSection source, LevelChunk target, @Nullable Registry<Biome> clientBiomes, boolean sameBiomes);
	}

	interface Palette {
		void vanadium$importStates(PalettedContainer<?> source);

		@Nullable Object vanadium$singleValue();

		PalettedContainer<?> vanadium$createSingle(Object value);
	}
}
