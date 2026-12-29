package com.vanadium.mixin.client.gui;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.gui.RedrawPacer;
import com.vanadium.render.gui.PacedItem;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.render.DynamicAtlasAllocator;
import net.minecraft.client.gui.render.GuiItemAtlas;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The game draws the icon of every enchanted item anew in every frame, each with draws of its own. Here
 * they keep their place in the atlas and take turns, so each moves {@code guiGlintFps} times a second.
 */
@Mixin(GuiItemAtlas.class)
abstract class GuiItemPaceMixin {
	@Unique private final RedrawPacer vanadium$pacer = new RedrawPacer();
	@Unique private boolean vanadium$started;

	@WrapOperation(method = "getOrUpdate", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/render/DynamicAtlasAllocator;getOrAllocate(Ljava/lang/Object;Z)Lnet/minecraft/client/gui/render/DynamicAtlasAllocator$Slot;"))
	private DynamicAtlasAllocator.Slot vanadium$takeTurns(DynamicAtlasAllocator<Object> atlas, Object item, boolean moving,
			Operation<DynamicAtlasAllocator.Slot> original) {
		var config = VanadiumCommon.config();
		if (!moving || !config.guiGlintRateLimit) return original.call(atlas, item, moving);
		if (!this.vanadium$started) {
			this.vanadium$started = true;
			this.vanadium$pacer.frame(System.nanoTime(), 1_000_000_000L / Math.clamp(config.guiGlintFps, 1, 1000));
		}
		DynamicAtlasAllocator.Slot slot = original.call(atlas, item, false);
		if (slot == null) return null;
		PacedItem icon = (PacedItem) slot;
		if (slot.state() != DynamicAtlasAllocator.SlotState.READY) {
			icon.vanadium$drawn(this.vanadium$pacer.time());
		} else if (icon.vanadium$drawn() != this.vanadium$pacer.time() && this.vanadium$pacer.due(icon.vanadium$drawn())) {
			icon.vanadium$drawn(this.vanadium$pacer.time());
			icon.vanadium$redraw();
		}
		return slot;
	}

	@Inject(method = "endFrame", at = @At("HEAD"))
	private void vanadium$endFrame(CallbackInfo ci) {
		this.vanadium$started = false;
	}
}
