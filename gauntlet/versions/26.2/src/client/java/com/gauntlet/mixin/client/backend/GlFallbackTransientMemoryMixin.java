package com.gauntlet.mixin.client.backend;

import com.gauntlet.core.render.RetireRing;
import com.mojang.blaze3d.util.TransientBlockAllocator;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Per-frame uploads on GPUs without persistent mapping.
 *
 * <p>Vanilla fills recycled buffers through unsynchronized maps but hands them back in the same
 * submit that used them, so the GPU may still be reading; hold them until it is done. Vanilla also
 * copies through the mapped pointer unchecked, so a driver that refuses the map takes the whole
 * process down; upload from ordinary memory instead.
 */
// Split so the version rename of the outer class also reaches the nested class name.
@Mixin(targets = "com.mojang.blaze3d.opengl.GlTransientMemory" + "$Fallback")
abstract class GlFallbackTransientMemoryMixin {
	@Unique private static boolean gauntlet$mapFailureLogged;

	@Shadow @Final private TransientBlockAllocator<?> blockAllocator;
	@Unique private final RetireRing gauntlet$inFlight = new RetireRing();
	/** Stand-in for a refused map; only set between the paired map and unmap calls. */
	@Unique private long gauntlet$scratch;
	@Unique private long gauntlet$scratchOffset;
	@Unique private long gauntlet$scratchLength;

	@Redirect(method = "rotate", at = @At(value = "INVOKE", target = "Ljava/lang/Runnable;run()V"))
	private void gauntlet$retireWhenGpuIsDone(Runnable retire) {
		gauntlet$inFlight.push(retire);
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void gauntlet$releaseOnClose(CallbackInfo ci) {
		if (gauntlet$scratch != 0L) {
			MemoryUtil.nmemFree(gauntlet$scratch);
			gauntlet$scratch = 0L;
		}
		gauntlet$inFlight.drain();
		blockAllocator.close();
	}

	@Redirect(method = {"uploadGpu", "multiUploadGpu"}, at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/opengl/GL33C;nglMapBufferRange(IJJI)J"))
	private long gauntlet$mapOrScratch(int target, long offset, long length, int access) {
		// Left over only if a previous copy threw before its unmap.
		MemoryUtil.nmemFree(gauntlet$scratch);
		gauntlet$scratch = 0L;
		long mapped = GL33C.nglMapBufferRange(target, offset, length, access);
		if (mapped != 0L || length <= 0L) {
			return mapped;
		}
		if (!gauntlet$mapFailureLogged) {
			gauntlet$mapFailureLogged = true;
			LoggerFactory.getLogger("Gauntlet").warn(
				"The graphics driver refused to map an upload buffer ({} bytes, GL error {}); copying instead", length, GL33C.glGetError());
		}
		gauntlet$scratchOffset = offset;
		gauntlet$scratchLength = length;
		return gauntlet$scratch = MemoryUtil.nmemAllocChecked(length);
	}

	@Redirect(method = {"uploadGpu", "multiUploadGpu"}, at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/opengl/GL33C;glUnmapBuffer(I)Z"))
	private boolean gauntlet$unmapOrUpload(int target) {
		long scratch = gauntlet$scratch;
		if (scratch == 0L) {
			return GL33C.glUnmapBuffer(target);
		}
		gauntlet$scratch = 0L;
		GL33C.nglBufferSubData(target, gauntlet$scratchOffset, gauntlet$scratchLength, scratch);
		MemoryUtil.nmemFree(scratch);
		return true;
	}
}
