package com.vanadium.mixin.client.engine;

import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.vanadium.visuals.PerformanceRecorder;
import com.vanadium.visuals.VisualsDiagnostics;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** This version does the whole frame in runTick and reads input right after showing the last one. */
@Mixin(value = Minecraft.class, priority = 10500)
abstract class MinecraftFramePacingMixin {
	@Unique private boolean vanadium$singleTick;
	@Unique private long vanadium$tickStartNs;

	@Inject(method = "runTick", at = @At("HEAD"))
	private void vanadium$onFrameHead(boolean advanceGameTime, CallbackInfo ci) {
		vanadium$singleTick = false;
		Minecraft mc = (Minecraft) (Object) this;
		// 1.21.11 polls inside flipFrame (before onRenderFrameEnd) via RenderSystemPollEventsMixin;
		// initialize frame diagnostics, polling monitor, and Win32 poll-gate state cleanly once at
		// runTick HEAD before onFrameHead runs.
		FrameStallDiagnostics.markPollCyclesOwnedByMixin();
		VanadiumPacerRuntime.onBeforeInputPoll(mc);
		VanadiumPacerRuntime.onFrameHead(mc);
	}

	@ModifyExpressionValue(method = "runTick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/DeltaTracker$Timer;advanceTime(JZ)I"))
	private int vanadium$countTicks(int ticks) {
		vanadium$singleTick = ticks == 1;
		return ticks;
	}

	@Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;tick()V"))
	private void vanadium$beforeSingleTick(boolean advanceGameTime, CallbackInfo ci) {
		if (vanadium$singleTick) {
			vanadium$singleTick = false;
			VanadiumPacerRuntime.beforeSingleTick((Minecraft) (Object) this);
		}
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void vanadium$onGameTick(CallbackInfo ci) {
		if (FrameStallDiagnostics.isEnabled()) {
			vanadium$tickStartNs = System.nanoTime();
			FrameStallDiagnostics.beginTick();
		} else {
			vanadium$tickStartNs = 0L;
		}
		VanadiumPacerRuntime.onGameTickRan();
	}

	@Inject(method = "tick", at = @At("RETURN"))
	private void vanadium$onGameTickEnd(CallbackInfo ci) {
		long start = vanadium$tickStartNs;
		vanadium$tickStartNs = 0L;
		if (start != 0L) {
			FrameStallDiagnostics.endTick(System.nanoTime() - start);
		}
	}

	@Inject(method = "runTick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/MouseHandler;handleAccumulatedMovement()V"))
	private void vanadium$beforeMouseMovement(boolean advanceGameTime, CallbackInfo ci) {
		Minecraft mc = (Minecraft) (Object) this;
		VanadiumPacerRuntime.beforeMouseMovement(mc);
		VisualsDiagnostics.onMouseSample(mc);
	}

	@Inject(method = "runTick", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/systems/RenderSystem;limitDisplayFPS(I)V"))
	private void vanadium$limit(boolean advanceGameTime, CallbackInfo ci) {
		PerformanceRecorder.enter("frameLimiter");
	}

	@Inject(method = "runTick", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/systems/RenderSystem;limitDisplayFPS(I)V", shift = At.Shift.AFTER))
	private void vanadium$limited(boolean advanceGameTime, CallbackInfo ci) {
		PerformanceRecorder.exit();
	}

	@Inject(method = "runTick", at = @At(value = "INVOKE", target = "Ljava/lang/Thread;yield()V"))
	private void vanadium$onRenderFrameEnd(boolean advanceGameTime, CallbackInfo ci) {
		VanadiumPacerRuntime.onRenderFrameEnd();
	}
}
