package com.vanadium.mixin.client.engine;

import com.vanadium.mixin.client.backend.CommandEncoderBackendAccessor;
import com.vanadium.render.backend.GlDxgiAsyncPresenter;
import com.vanadium.render.backend.GlEncoderBridge;
import com.vanadium.render.backend.GlFrameWait;
import com.vanadium.render.backend.VulkanDxgiAsyncPresenter;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.GpuSurface;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stage 2 pre-present cadence alignment hook inside {@code Minecraft.renderFrame}, invoked
 * immediately AFTER {@code CommandEncoder.submit()} and BEFORE {@code GpuSurface.present()} so
 * GPU command execution overlaps the residual wait and present intervals stay flat across both
 * 20 Hz game-tick frames and non-tick frames.
 *
 * <p>On uncapped OpenGL frames, also brackets the final {@code submit()} + {@code present()} using
 * the actual submitted encoder (zero extra frontend allocations on Vulkan or OpenGL) so
 * {@code GlCommandEncoder} runs {@code glfwSwapBuffers} before waiting on the oldest in-flight
 * fence and rotating transient memory, guaranteed to drain on skipped or exceptional exits too.
 * A native AMD swap backoff leaves both operations in submit instead.
 */
@Mixin(value = Minecraft.class, priority = 10500)
abstract class MinecraftPrePresentPacingMixin {
	@Shadow @Final private GpuSurface windowSurface;
	@Unique private static final boolean VANADIUM$DIAG_GL = Boolean.getBoolean("vanadium.diag.gl");
	@Unique private static final String VANADIUM$DEFER_OVERRIDE = System.getProperty("vanadium.gl.deferWait");
	@Unique private GlEncoderBridge vanadium$deferredGlEncoder;
	@Unique private boolean vanadium$traceGlSwap;
	@Unique private GlFrameWait vanadium$swapMonitor;

	@Inject(method = "renderFrame", at = @At("HEAD"))
	private void vanadium$pollDxgiReadyAtFrameStart(boolean advanceGameTime, CallbackInfo ci) {
		vanadium$traceGlSwap = false;
		if (GlDxgiAsyncPresenter.isActive()) {
			GlDxgiAsyncPresenter.pollReadyFrames();
		} else if (VulkanDxgiAsyncPresenter.isActive()) {
			VulkanDxgiAsyncPresenter.pollReadyFrames();
		}
	}

	@WrapOperation(
		method = "renderFrame",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/CommandEncoder;submit()V"),
		require = 0
	)
	private void vanadium$onFinalSubmit(CommandEncoder encoder, Operation<Void> original) {
		VanadiumPacerRuntime.onPreSubmit();
		vanadium$deferredGlEncoder = null;
		GlEncoderBridge gl = null;
		GlEncoderBridge submittedGl = (Object) encoder instanceof CommandEncoderBackendAccessor acc
			&& acc.vanadium$backend() instanceof GlEncoderBridge bridge ? bridge : null;
		vanadium$traceGlSwap = submittedGl != null && FrameStallDiagnostics.isEnabled();
		if (submittedGl != null && VanadiumPacerRuntime.allowGlDeepQueue()
			&& windowSurface != null && windowSurface.isAcquired()) {
			gl = submittedGl;
			vanadium$deferredGlEncoder = gl;
		}
		GlFrameWait monitor = gl == null ? null : gl.vanadium$nativeFrameWait();
		if (monitor != null) {
			Minecraft mc = (Minecraft) (Object) this;
			int distance = mc.hasSingleplayerServer() ? mc.options.renderDistance().get() : mc.options.getEffectiveRenderDistance();
			if (!GlFrameWait.monitorSwaps(VanadiumPacerRuntime.allowGlFrameProbe(),
					GlDxgiAsyncPresenter.ownsCurrentFrame(), distance, VANADIUM$DEFER_OVERRIDE)) {
				monitor = null;
			}
		}
		if (vanadium$swapMonitor != monitor) {
			if (vanadium$swapMonitor != null) vanadium$swapMonitor.resetSwaps();
			vanadium$swapMonitor = monitor;
		}
		// Leaving the encoder unarmed keeps the existing mandatory wait and memory rotation
		// together in submit(). The queue depth and the number of waits are unchanged.
		if (gl != null && (monitor == null || !monitor.waitBeforeSwap())) gl.vanadium$armDeferredRetirement();
		boolean submitted = false;
		try {
			original.call(encoder);
			submitted = true;
		} finally {
			if (!submitted && gl != null) {
				vanadium$deferredGlEncoder = null;
				if (vanadium$swapMonitor != null) vanadium$swapMonitor.resetSwaps();
				gl.vanadium$drainDeferredRetirement();
			}
		}
	}

	@WrapOperation(
		method = "renderFrame",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/GpuSurface;present()V")
	)
	private void vanadium$onPresent(GpuSurface surface, Operation<Void> original) {
		VanadiumPacerRuntime.onPrePresent();
		GlEncoderBridge gl = vanadium$deferredGlEncoder;
		vanadium$deferredGlEncoder = null;
		boolean traceSwap = vanadium$traceGlSwap && !GlDxgiAsyncPresenter.ownsCurrentFrame();
		long swapStartNs = traceSwap || (gl != null && (VANADIUM$DIAG_GL || vanadium$swapMonitor != null)) ? System.nanoTime() : 0L;
		try {
			original.call(surface);
			if (swapStartNs != 0L) {
				long now = System.nanoTime();
				long swapNs = now - swapStartNs;
				if (gl != null && vanadium$swapMonitor != null) {
					vanadium$swapMonitor.observeSwap(now, swapNs);
				}
				if (traceSwap) FrameStallDiagnostics.addCommitNs(swapNs);
				if (VANADIUM$DIAG_GL && gl != null) gl.vanadium$recordDiagSwap(swapNs);
			}
		} finally {
			if (gl != null) {
				if (GlDxgiAsyncPresenter.isActive()) {
					GlDxgiAsyncPresenter.pollReadyFrames();
					gl.vanadium$markSubmitCompletedThrough(GlDxgiAsyncPresenter.completedPriorSubmitIndex());
				}
				gl.vanadium$drainDeferredRetirement();
			}
		}
		VanadiumPacerRuntime.onPostPresent();
	}

	@Inject(method = "renderFrame", at = @At("RETURN"))
	private void vanadium$drainSkippedGlRetirement(boolean advanceGameTime, CallbackInfo ci) {
		GlEncoderBridge gl = vanadium$deferredGlEncoder;
		if (gl != null) {
			if (vanadium$swapMonitor != null) vanadium$swapMonitor.resetSwaps();
			vanadium$deferredGlEncoder = null;
			if (GlDxgiAsyncPresenter.isActive()) {
				GlDxgiAsyncPresenter.pollReadyFrames();
				gl.vanadium$markSubmitCompletedThrough(GlDxgiAsyncPresenter.completedPriorSubmitIndex());
			}
			gl.vanadium$drainDeferredRetirement();
		}
	}
}
