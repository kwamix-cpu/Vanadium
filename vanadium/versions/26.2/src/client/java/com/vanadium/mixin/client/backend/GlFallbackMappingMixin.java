package com.vanadium.mixin.client.backend;

import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A driver can refuse an upload map. Preserve the scratch-copy fallback even when Sodium
 * owns buffer retirement. Release an abandoned scratch area before a mod can cancel close.
 */
@Mixin(targets = "com.mojang.blaze3d.opengl.GlTransientMemory" + "$Fallback", priority = 1100)
abstract class GlFallbackMappingMixin {
	@Unique private static boolean vanadium$mapFailureLogged;

	/** Stand-in for a refused map; only set between the paired map and unmap calls. */
	@Unique private long vanadium$scratch;
	@Unique private long vanadium$scratchOffset;
	@Unique private long vanadium$scratchLength;

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$releaseScratch(CallbackInfo ci) {
		if (vanadium$scratch != 0L) {
			MemoryUtil.nmemFree(vanadium$scratch);
			vanadium$scratch = 0L;
		}
	}

	@Redirect(method = {"uploadGpu", "multiUploadGpu"}, at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/opengl/GL33C;nglMapBufferRange(IJJI)J"))
	private long vanadium$mapOrScratch(int target, long offset, long length, int access) {
		// Left over only if a previous copy threw before its unmap.
		MemoryUtil.nmemFree(vanadium$scratch);
		vanadium$scratch = 0L;
		long mapped = GL33C.nglMapBufferRange(target, offset, length, access);
		if (mapped != 0L || length <= 0L) {
			return mapped;
		}
		if (!vanadium$mapFailureLogged) {
			vanadium$mapFailureLogged = true;
			LoggerFactory.getLogger("Vanadium").warn(
				"The graphics driver refused to map an upload buffer ({} bytes, GL error {}); copying instead", length, GL33C.glGetError());
		}
		vanadium$scratchOffset = offset;
		vanadium$scratchLength = length;
		return vanadium$scratch = MemoryUtil.nmemAllocChecked(length);
	}

	@Redirect(method = {"uploadGpu", "multiUploadGpu"}, at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/opengl/GL33C;glUnmapBuffer(I)Z"))
	private boolean vanadium$unmapOrUpload(int target) {
		long scratch = vanadium$scratch;
		if (scratch == 0L) {
			return GL33C.glUnmapBuffer(target);
		}
		vanadium$scratch = 0L;
		GL33C.nglBufferSubData(target, vanadium$scratchOffset, vanadium$scratchLength, scratch);
		MemoryUtil.nmemFree(scratch);
		return true;
	}
}
