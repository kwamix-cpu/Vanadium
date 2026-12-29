package com.vanadium.mixin.client.visuals;

import com.vanadium.core.visuals.ChunkFadeMath;
import com.vanadium.visuals.VisualsRuntime;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Eases newly uploaded sections in with a cubic ease-out instead of vanilla's linear ramp. */
@Mixin(SectionRenderDispatcher.RenderSection.class)
public abstract class RenderSectionFadeMixin {
	@ModifyReturnValue(method = "getVisibility", at = @At("RETURN"))
	private float vanadium$easeOut(float linear) {
		if (linear <= 0.0f || linear >= 1.0f || !VisualsRuntime.smoothChunkFade()) {
			return linear;
		}
		return ChunkFadeMath.easeOutCubic(linear);
	}

	/**
	 * 26.3 passes the fade duration into {@code getVisibility(now, fadeDuration)}. Vanilla's
	 * fade is off at 0; otherwise the configured duration replaces its slider value.
	 */
	@ModifyVariable(method = "getVisibility", at = @At("HEAD"), argsOnly = true, ordinal = 1)
	private long vanadium$fadeDuration(long vanillaMs) {
		if (vanillaMs <= 0L || !VisualsRuntime.smoothChunkFade()) {
			return vanillaMs;
		}
		long configured = ChunkFadeMath.fadeDurationMs(VisualsRuntime.cfg().visualChunkFadeDurationSeconds);
		return configured > 0L ? configured : vanillaMs;
	}
}
