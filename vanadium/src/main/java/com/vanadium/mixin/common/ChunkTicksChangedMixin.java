package com.vanadium.mixin.common;

import com.vanadium.engine.chunk.ChunkResave;
import net.minecraft.world.ticks.LevelChunkTicks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Whether ticks were added or taken since the chunk was read. */
@Mixin(LevelChunkTicks.class)
abstract class ChunkTicksChangedMixin implements ChunkResave.Ticks {
	@Unique private boolean vanadium$changed;

	@Inject(method = {"schedule", "removeIf"}, at = @At("HEAD"))
	private void vanadium$added(CallbackInfo ci) {
		vanadium$changed = true;
	}

	@Inject(method = "poll", at = @At("HEAD"))
	private void vanadium$taken(CallbackInfoReturnable<?> cir) {
		vanadium$changed = true;
	}

	@Override
	public boolean vanadium$changed() {
		return vanadium$changed;
	}
}
