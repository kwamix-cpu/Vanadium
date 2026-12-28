package com.vanadium.mixin.client.ui;

import com.vanadium.ui.DiagnosticsHud;
import com.vanadium.ui.VanadiumSettingsScreen;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.world.entity.EquipmentSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Draws the optional diagnostics overlay on top of the in-game HUD and avoids per-frame enum array cloning. */
@Mixin(Hud.class)
public abstract class HudDiagnosticsMixin {
	@Unique private static final EquipmentSlot[] VANADIUM$EQUIPMENT_SLOTS = EquipmentSlot.values();

	@Redirect(
		method = "extractCameraOverlays",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/EquipmentSlot;values()[Lnet/minecraft/world/entity/EquipmentSlot;")
	)
	private static EquipmentSlot[] vanadium$cachedEquipmentSlots() {
		return VANADIUM$EQUIPMENT_SLOTS;
	}

	@Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V", at = @At("TAIL"))
	private void vanadium$diagnosticsOverlay(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		DiagnosticsHud.render(graphics);
	}

	/** The settings window is see-through, so the crosshair would sit in the middle of the options. */
	@Inject(method = "extractCrosshair", at = @At("HEAD"), cancellable = true, require = 0)
	private void vanadium$hideCrosshairBehindSettings(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		if (Minecraft.getInstance().gui.screen() instanceof VanadiumSettingsScreen) ci.cancel();
	}
}
