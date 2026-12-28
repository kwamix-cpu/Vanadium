package com.vanadium.mixin.common;

import com.vanadium.engine.chunk.ChunkResave;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tracks {@link ChunkAccess#incrementInhabitedTime} updates (which mutate {@code inhabitedTime}
 * without setting the chunk's unsaved flag) so chunks whose initial read-time resave was skipped
 * still persist local-difficulty progression on unload.
 */
@Mixin(ChunkAccess.class)
abstract class ChunkInhabitedTimeMixin implements ChunkResave.Inhabited {
	@Unique
	private boolean vanadium$inhabitedChanged;

	@Inject(method = "incrementInhabitedTime", at = @At("RETURN"))
	private void vanadium$markInhabitedChanged(CallbackInfo ci) {
		this.vanadium$inhabitedChanged = true;
	}

	@Override
	public boolean vanadium$takeInhabitedChanged() {
		if (!this.vanadium$inhabitedChanged) {
			return false;
		}
		this.vanadium$inhabitedChanged = false;
		return true;
	}

	@Override
	public void vanadium$clearInhabitedChanged() {
		this.vanadium$inhabitedChanged = false;
	}
}
