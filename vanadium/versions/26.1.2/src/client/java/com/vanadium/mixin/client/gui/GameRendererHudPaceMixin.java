package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.HudPacer;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Skips the HUD layout of frames that reuse the previous one (see {@link HudPacer}) and times extract/render phases for stall diagnostics. */
@Mixin(GameRenderer.class)
abstract class GameRendererHudPaceMixin {
	@Unique private long vanadium$extractStartNs;
	@Unique private long vanadium$renderStartNs;
	@Unique private long vanadium$guiStartNs;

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
	}

	@Inject(method = "render", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V"))
	private void vanadium$beginGuiDiag(CallbackInfo ci) {
		vanadium$guiStartNs = FrameStallDiagnostics.isEnabled() ? System.nanoTime() : 0L;
	}

	@Inject(method = "render", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V",
		shift = At.Shift.AFTER))
	private void vanadium$endGuiDiag(CallbackInfo ci) {
		long start = vanadium$guiStartNs;
		vanadium$guiStartNs = 0L;
		if (start != 0L) {
			FrameStallDiagnostics.addGuiNs(System.nanoTime() - start);
		}
	}

	@Inject(method = "render", at = @At("RETURN"))
	private void vanadium$endRenderDiag(CallbackInfo ci) {
		long start = vanadium$renderStartNs;
		vanadium$renderStartNs = 0L;
		if (start != 0L) {
			FrameStallDiagnostics.addRenderNs(System.nanoTime() - start);
		}
	}

	@Inject(method = "extractGui", at = @At("RETURN"))
	private void vanadium$endLayout(CallbackInfo ci) {
		HudPacer.endLayout();
	}

	@WrapOperation(method = "extractGui", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/Gui;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"))
	private void vanadium$paceHud(Gui gui, GuiGraphicsExtractor graphics, DeltaTracker delta, Operation<Void> original) {
		Runnable layout = () -> original.call(gui, graphics, HudPacer.delta(delta));
		if (!HudPacer.reuse(Minecraft.getInstance(), delta, layout)) layout.run();
	}

	@WrapOperation(method = "extractGui", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/Gui;extractSavingIndicator(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"))
	private void vanadium$paceSavingIndicator(Gui gui, GuiGraphicsExtractor graphics, DeltaTracker delta, Operation<Void> original) {
		if (!HudPacer.reusing()) original.call(gui, graphics, HudPacer.delta(delta));
	}

	@WrapOperation(method = "extractGui", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/Gui;extractDebugOverlay(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"))
	private void vanadium$paceDebugOverlay(Gui gui, GuiGraphicsExtractor graphics, Operation<Void> original) {
		if (!HudPacer.reusing()) original.call(gui, graphics);
	}

	@WrapOperation(method = "extractGui", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/components/toasts/ToastManager;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"))
	private void vanadium$paceToasts(ToastManager toasts, GuiGraphicsExtractor graphics, Operation<Void> original) {
		if (!HudPacer.reusing()) original.call(toasts, graphics);
	}
}
