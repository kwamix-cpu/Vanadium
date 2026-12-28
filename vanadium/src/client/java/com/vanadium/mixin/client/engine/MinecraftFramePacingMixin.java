package com.vanadium.mixin.client.engine;

import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.vanadium.visuals.VisualsDiagnostics;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Coordinates Vanadium's two-stage frame pacer (Stage 1 at {@code runTick} HEAD, 20 Hz game-tick
 * tracking at {@code tick} HEAD, and fallback/end-of-frame tracking at {@code renderFrame} TAIL).
 * Paired Aurora clients provide their FPS cap before frame hooks read it.
 */
@Mixin(value = Minecraft.class, priority = 10500)
abstract class MinecraftFramePacingMixin {
	@Unique private MouseHandler vanadium$pendingMouse;
	@Unique private boolean vanadium$singleTick;
	@Unique private long vanadium$tickStartNs;

	@Inject(
		method = "run",
		at = @At(value = "INVOKE", target = "Lcom/mojang/jtracy/DiscontinuousFrame;start()V", shift = At.Shift.AFTER)
	)
	private void vanadium$onBeforeRunPollEvents(CallbackInfo ci) {
		VanadiumPacerRuntime.onBeforeInputPoll((Minecraft) (Object) this);
	}

	@Inject(method = "runTick", at = @At("HEAD"))
	private void vanadium$onFrameHead(boolean advanceGameTime, CallbackInfo ci) {
		vanadium$singleTick = false;
		VanadiumPacerRuntime.onFrameHead((Minecraft) (Object) this);
	}

	@ModifyExpressionValue(method = "runTick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/DeltaTracker$Timer;advanceGameTime(J)I"))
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

	@WrapWithCondition(method = "runTick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/MouseHandler;handleAccumulatedMovement()V"))
	private boolean vanadium$beforeMouseMovement(MouseHandler handler) {
		Minecraft mc = (Minecraft) (Object) this;
		if (VanadiumPacerRuntime.prepareLateMouse(mc)) {
			vanadium$pendingMouse = handler;
			return false;
		}
		VanadiumPacerRuntime.beforeMouseMovement(mc);
		VisualsDiagnostics.onMouseSample(mc);
		return true;
	}

	// The surface wait ends before advanceRealTime, even when acquisition failed.
	// RETURN also covers an already acquired surface that skips the whole update.
	@Inject(method = "renderFrame", at = {
		@At(value = "INVOKE", target = "Lnet/minecraft/client/DeltaTracker$Timer;advanceRealTime(J)V"),
		@At("RETURN")
	})
	private void vanadium$consumeLateMouse(CallbackInfo ci) {
		MouseHandler handler = vanadium$pendingMouse;
		if (handler != null) {
			vanadium$pendingMouse = null;
			Minecraft mc = (Minecraft) (Object) this;
			VanadiumPacerRuntime.refreshLateMouse(mc);
			VisualsDiagnostics.onMouseSample(mc);
			handler.handleAccumulatedMovement();
		}
	}

	@Inject(method = "renderFrame", at = @At("TAIL"))
	private void vanadium$onRenderFrameEnd(boolean advanceGameTime, CallbackInfo ci) {
		VanadiumPacerRuntime.onRenderFrameEnd();
	}
}
