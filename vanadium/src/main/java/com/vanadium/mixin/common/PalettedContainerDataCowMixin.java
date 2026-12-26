package com.vanadium.mixin.common;

import com.vanadium.engine.chunk.PalettedContainerDataCowAccess;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Adds a monotonic {@code volatile} copy-on-write flag to {@link PalettedContainer.Data}.
 */
@Mixin(PalettedContainer.Data.class)
abstract class PalettedContainerDataCowMixin implements PalettedContainerDataCowAccess {
	@Unique
	private volatile boolean vanadium$shared;

	@Override
	public boolean vanadium$isShared() {
		return this.vanadium$shared;
	}

	@Override
	public void vanadium$markShared() {
		// A section may already be shared by a packet, a render region and a save snapshot.
		if (!this.vanadium$shared) this.vanadium$shared = true;
	}
}
