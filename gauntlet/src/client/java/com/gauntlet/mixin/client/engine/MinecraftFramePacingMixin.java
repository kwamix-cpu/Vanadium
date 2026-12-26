package com.gauntlet.mixin.client.engine;

import com.gauntlet.render.pacing.GauntletPacerRuntime;
import com.gauntlet.visuals.VisualsDiagnostics;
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
 * Coordinates Gauntlet's two-stage frame pacer (Stage 1 at {@code runTick} HEAD, 20 Hz game-tick
 * tracking at {@code tick} HEAD, and fallback/end-of-frame tracking at {@code renderFrame} TAIL).
 * Paired Aurora clients provide their FPS cap before frame hooks read it.
 */
@Mixin(value = Minecraft.class, priority = 10500)
abstract class MinecraftFramePacingMixin {
	@Unique private MouseHandler gauntlet$pendingMouse;
	@Unique private boolean gauntlet$singleTick;

	@Inject(
		method = "run",
		at = @At(value = "INVOKE", target = "Lcom/mojang/jtracy/DiscontinuousFrame;start()V", shift = At.Shift.AFTER)
	)
	private void gauntlet$onBeforeRunPollEvents(CallbackInfo ci) {
		GauntletPacerRuntime.onBeforeInputPoll((Minecraft) (Object) this);
	}

	@Inject(method = "runTick", at = @At("HEAD"))
	private void gauntlet$onFrameHead(boolean advanceGameTime, CallbackInfo ci) {
		gauntlet$singleTick = false;
		GauntletPacerRuntime.onFrameHead((Minecraft) (Object) this);
	}

	@ModifyExpressionValue(method = "runTick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/DeltaTracker$Timer;advanceGameTime(J)I"))
	private int gauntlet$countTicks(int ticks) {
		gauntlet$singleTick = ticks == 1;
		return ticks;
	}

	@Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;tick()V"))
	private void gauntlet$beforeSingleTick(boolean advanceGameTime, CallbackInfo ci) {
		if (gauntlet$singleTick) {
			gauntlet$singleTick = false;
			GauntletPacerRuntime.beforeSingleTick((Minecraft) (Object) this);
		}
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void gauntlet$onGameTick(CallbackInfo ci) {
		GauntletPacerRuntime.onGameTickRan();
	}

	@WrapWithCondition(method = "runTick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/MouseHandler;handleAccumulatedMovement()V"))
	private boolean gauntlet$beforeMouseMovement(MouseHandler handler) {
		Minecraft mc = (Minecraft) (Object) this;
		if (GauntletPacerRuntime.prepareLateMouse(mc)) {
			gauntlet$pendingMouse = handler;
			return false;
		}
		GauntletPacerRuntime.beforeMouseMovement(mc);
		VisualsDiagnostics.onMouseSample(mc);
		return true;
	}

	// The surface wait ends before advanceRealTime, even when acquisition failed.
	// RETURN also covers an already acquired surface that skips the whole update.
	@Inject(method = "renderFrame", at = {
		@At(value = "INVOKE", target = "Lnet/minecraft/client/DeltaTracker$Timer;advanceRealTime(J)V"),
		@At("RETURN")
	})
	private void gauntlet$consumeLateMouse(CallbackInfo ci) {
		MouseHandler handler = gauntlet$pendingMouse;
		if (handler != null) {
			gauntlet$pendingMouse = null;
			Minecraft mc = (Minecraft) (Object) this;
			GauntletPacerRuntime.refreshLateMouse(mc);
			VisualsDiagnostics.onMouseSample(mc);
			handler.handleAccumulatedMovement();
		}
	}

	@Inject(method = "renderFrame", at = @At("TAIL"))
	private void gauntlet$onRenderFrameEnd(boolean advanceGameTime, CallbackInfo ci) {
		GauntletPacerRuntime.onRenderFrameEnd();
	}
}
