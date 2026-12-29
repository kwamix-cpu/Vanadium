package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.HudDraw;
import com.vanadium.render.gui.HudPacer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the draws of a HUD layout for the frames that reuse it (see {@link HudPacer}). The vertex
 * buffers move on to their next slot when the layout is dropped, instead of after every frame.
 */
@Mixin(GuiRenderer.class)
abstract class GuiRendererHudPaceMixin {
	@Shadow @Final GuiRenderState renderState;
	@Shadow @Final private List<Object> draws;
	@Shadow @Final private Map<VertexFormat, MappableRingBuffer> vertexBuffers;
	@Shadow @Final private Map<Object, ?> oversizedItemRenderers;
	@Shadow private int firstDrawIndexAfterBlur;

	/** The draws are held for later frames. Set before drawing, so a failed draw leaves nothing behind. */
	@Unique private boolean vanadium$held;
	@Unique private boolean vanadium$foreign;

	@WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;prepare()V"))
	private void vanadium$reuseLayout(GuiRenderer self, Operation<Void> original) {
		if (HudPacer.reusing()) {
			if (this.vanadium$usable()) {
				this.vanadium$lookForOthers();
				return;
			}
			HudPacer.layOutLate();
		}
		if (this.vanadium$held) {
			this.vanadium$held = false;
			for (MappableRingBuffer buffer : this.vertexBuffers.values()) buffer.rotate();
			this.draws.clear();
			this.firstDrawIndexAfterBlur = Integer.MAX_VALUE;
		}
		boolean keep = HudPacer.wantsKeep() && this.oversizedItemRenderers.isEmpty();
		original.call(self);
		this.vanadium$held = keep && this.oversizedItemRenderers.isEmpty() && !this.draws.isEmpty();
		HudPacer.keep(this.vanadium$held ? this::vanadium$usable : null);
	}

	@Unique
	private boolean vanadium$usable() {
		for (Object draw : this.draws) {
			if (!((HudDraw) draw).vanadium$usable()) return false;
		}
		return this.vanadium$held;
	}

	@Unique
	private void vanadium$lookForOthers() {
		this.vanadium$foreign = false;
		this.renderState.forEachElement(element -> this.vanadium$foreign = true, GuiRenderState.TraverseRange.ALL);
		this.renderState.forEachText(text -> this.vanadium$foreign = true);
		this.renderState.forEachItem(item -> this.vanadium$foreign = true);
		this.renderState.forEachPictureInPicture(picture -> this.vanadium$foreign = true);
		if (this.vanadium$foreign) HudPacer.foreignElements();
	}

	@WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/MappableRingBuffer;rotate()V"))
	private void vanadium$keepVertices(MappableRingBuffer buffer, Operation<Void> original) {
		if (!this.vanadium$held) original.call(buffer);
	}

	@WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Ljava/util/List;clear()V"))
	private void vanadium$keepDraws(List<?> list, Operation<Void> original) {
		if (!this.vanadium$held || list != this.draws) original.call(list);
	}

	@WrapOperation(method = "render", at = @At(value = "FIELD", opcode = 181 /* PUTFIELD */,
		target = "Lnet/minecraft/client/gui/render/GuiRenderer;firstDrawIndexAfterBlur:I"))
	private void vanadium$keepBlurSplit(GuiRenderer self, int value, Operation<Void> original) {
		if (!this.vanadium$held) original.call(self, value);
	}

	@Inject(method = "render", at = @At("RETURN"))
	private void vanadium$endFrame(CallbackInfo ci) {
		HudPacer.endFrame();
	}
}
