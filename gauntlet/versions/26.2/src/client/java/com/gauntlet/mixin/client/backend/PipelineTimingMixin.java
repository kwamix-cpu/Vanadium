package com.gauntlet.mixin.client.backend;

import com.gauntlet.visuals.VisualsDiagnostics;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Time synchronous backend compilation only. Background jobs do not block this frame here. */
@Mixin(value = VulkanDevice.class, targets = "com.mojang.blaze3d.opengl.GlDevice")
abstract class PipelineTimingMixin {
	@Unique private long gauntlet$compileStart;

	@Inject(method = "compilePipeline", at = @At("HEAD"))
	private void gauntlet$beginCompile(CallbackInfoReturnable<?> cir) {
		if (RenderSystem.isOnRenderThread()) {
			gauntlet$compileStart = VisualsDiagnostics.recording() ? System.nanoTime() : 0L;
		}
	}

	@Inject(method = "compilePipeline", at = @At("RETURN"))
	private void gauntlet$endCompile(CallbackInfoReturnable<?> cir) {
		if (RenderSystem.isOnRenderThread() && gauntlet$compileStart != 0L) {
			VisualsDiagnostics.pipelineCompiled(System.nanoTime() - gauntlet$compileStart);
			gauntlet$compileStart = 0L;
		}
	}
}
