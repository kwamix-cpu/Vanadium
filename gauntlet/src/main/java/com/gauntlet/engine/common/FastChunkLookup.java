package com.gauntlet.engine.common;

import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/**
 * Common hook implemented by {@code ClientLevel} (and optionally other levels) so shared
 * common-side fast paths can bypass generic {@code Level.getChunk} dispatch and skip
 * empty entity-collision queries without importing client-only types.
 */
public interface FastChunkLookup {
	@Nullable LevelChunk gauntlet$getLoadedChunk(int chunkX, int chunkZ);

	default boolean gauntlet$hasCollidableEntities() {
		return true;
	}
}
