package com.vanadium.mixin.client.gui;

import com.vanadium.platform.Win32DisplayRuntime;
import com.vanadium.render.backend.GlDxgiAsyncPresenter;
import com.vanadium.render.gui.HudPacer;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Skips the HUD extraction of frames that reuse the previous HUD (see {@link HudPacer}) and times render/extract phases for stall diagnostics. */
@Mixin(GameRenderer.class)
abstract class GameRendererHudPaceMixin {
	@Unique private long vanadium$extractStartNs;
	@Unique private long vanadium$renderStartNs;
	@Unique private long vanadium$renderStartCycles;

	@Inject(method = "extract", at = @At("HEAD"))
	private void vanadium$beginExtractDiag(DeltaTracker delta, boolean inWorld, CallbackInfo ci) {
		vanadium$extractStartNs = FrameStallDiagnostics.isEnabled() ? System.nanoTime() : 0L;
	}

	@Inject(method = "extract", at = @At("RETURN"))
	private void vanadium$endExtractDiag(DeltaTracker delta, boolean inWorld, CallbackInfo ci) {
		long start = vanadium$extractStartNs;
		vanadium$extractStartNs = 0L;
		if (start != 0L) {
			FrameStallDiagnostics.addExtractNs(System.nanoTime() - start);
		}
	}

	@Inject(method = "render", at = @At("HEAD"))
	private void vanadium$beginRenderDiag(CallbackInfo ci) {
		vanadium$renderStartNs = FrameStallDiagnostics.isEnabled() ? System.nanoTime() : 0L;
		vanadium$renderStartCycles = vanadium$renderStartNs != 0L && GlDxgiAsyncPresenter.ownsCurrentFrame()
			? Win32DisplayRuntime.renderThreadCyclesFast() : 0L;
	}

	@Inject(method = "renderLevel", at = @At("HEAD"), require = 0)
	private void vanadium$beginWorldDiag(CallbackInfo ci) {
		if (vanadium$renderStartNs != 0L) FrameStallDiagnostics.beginWorld(System.nanoTime());
	}

	@Inject(method = "renderLevel", at = @At("RETURN"), require = 0)
	private void vanadium$endWorldDiag(CallbackInfo ci) {
		if (vanadium$renderStartNs != 0L) FrameStallDiagnostics.endWorld(System.nanoTime());
	}

	@Inject(method = "render", at = @At("RETURN"))
	private void vanadium$endRenderDiag(CallbackInfo ci) {
		long start = vanadium$renderStartNs;
		vanadium$renderStartNs = 0L;
		if (start != 0L) {
			long elapsed = System.nanoTime() - start;
			FrameStallDiagnostics.addRenderNs(elapsed);
			if (elapsed >= 2_000_000L && vanadium$renderStartCycles != 0L) {
				FrameStallDiagnostics.recordRenderCycles(Win32DisplayRuntime.renderThreadCyclesFast() - vanadium$renderStartCycles);
			}
		}
	}

	@WrapOperation(
		method = "extract",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;extractRenderState(Lnet/minecraft/client/DeltaTracker;ZZ)V")
	)
	private void vanadium$paceHud(Gui gui, DeltaTracker delta, boolean inWorld, boolean resourcesLoaded, Operation<Void> original) {
		long start = vanadium$extractStartNs != 0L ? System.nanoTime() : 0L;
		HudPacer.extract(Minecraft.getInstance(), gui, delta, inWorld, resourcesLoaded, original);
		if (start != 0L) FrameStallDiagnostics.addHudExtractNs(System.nanoTime() - start);
	}
}
