package com.vanadium.mixin.client.visuals;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.util.ARGB;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Eliminates the four per-extract {@code ARGB.vector3fFromRGB24(int)} {@link Vector3f} allocations
 * in MC 26.2 {@link LightmapRenderStateExtractor#extract} (MC 26.3 fixed this in vanilla).
 * Safe because {@link LightmapRenderState} is render-thread-owned and {@code LightmapInputs} copies
 * raw float bits rather than retaining vector references.
 */
@Mixin(LightmapRenderStateExtractor.class)
public abstract class LightmapExtractorZeroAllocRgbMixin {
	@Unique
	private final Vector3f[] vanadium$rgbScratch = {
		new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()
	};
	@Unique
	private int vanadium$rgbIndex;

	@Inject(method = "extract", at = @At("HEAD"))
	private void vanadium$resetRgbScratch(LightmapRenderState state, float partialTick, CallbackInfo ci) {
		this.vanadium$rgbIndex = 0;
	}

	@WrapOperation(
		method = "extract",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/util/ARGB;vector3fFromRGB24(I)Lorg/joml/Vector3f;")
	)
	private Vector3f vanadium$reuseRgbVector(int rgb24, Operation<Vector3f> original) {
		int idx = this.vanadium$rgbIndex++;
		if (idx < this.vanadium$rgbScratch.length) {
			return this.vanadium$rgbScratch[idx].set(
				ARGB.redFloat(rgb24),
				ARGB.greenFloat(rgb24),
				ARGB.blueFloat(rgb24)
			);
		}
		return original.call(rgb24);
	}
}
