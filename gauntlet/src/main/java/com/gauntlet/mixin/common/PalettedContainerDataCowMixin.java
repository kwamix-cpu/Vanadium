package com.gauntlet.mixin.common;

import com.gauntlet.engine.chunk.PalettedContainerDataCowAccess;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Adds a monotonic {@code volatile} copy-on-write flag to {@link PalettedContainer.Data}.
 */
@Mixin(PalettedContainer.Data.class)
abstract class PalettedContainerDataCowMixin implements PalettedContainerDataCowAccess {
	@Unique
	private volatile boolean gauntlet$shared;

	@Override
	public boolean gauntlet$isShared() {
		return this.gauntlet$shared;
	}

	@Override
	public void gauntlet$markShared() {
		// A section may already be shared by a packet, a render region and a save snapshot.
		if (!this.gauntlet$shared) this.gauntlet$shared = true;
	}
}
