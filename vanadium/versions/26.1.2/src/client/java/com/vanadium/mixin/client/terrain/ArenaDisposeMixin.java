package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.ArenaUploads;
import com.vanadium.render.terrain.SectionArena;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Leaving a world gives the memory back at once instead of when the next one is drawn. */
@Mixin(SectionRenderDispatcher.class)
abstract class ArenaDisposeMixin implements ArenaUploads.Owner {
	@Unique private final ArenaUploads vanadium$uploads = new ArenaUploads();

	@Shadow
	public abstract void lock();

	@Shadow
	public abstract void unlock();

	@Override
	public ArenaUploads vanadium$uploads() {
		return this.vanadium$uploads;
	}

	@Inject(method = "dispose", at = @At("RETURN"))
	private void vanadium$release(CallbackInfo ci) {
		this.lock();
		try {
			this.vanadium$uploads.discard();
		} finally {
			this.unlock();
		}
		SectionArena.releaseFreed();
	}
}
