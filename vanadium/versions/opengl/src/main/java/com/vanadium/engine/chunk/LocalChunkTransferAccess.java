package com.vanadium.engine.chunk;

import net.minecraft.world.level.chunk.PalettedContainer;
import org.jspecify.annotations.Nullable;

/** Minimal bridge required by shared {@code PalettedContainerFastMixin} on OpenGL-only versions. */
public interface LocalChunkTransferAccess {
	interface Palette {
		void vanadium$importStates(PalettedContainer<?> source);

		@Nullable Object vanadium$singleValue();

		PalettedContainer<?> vanadium$createSingle(Object value);
	}
}
