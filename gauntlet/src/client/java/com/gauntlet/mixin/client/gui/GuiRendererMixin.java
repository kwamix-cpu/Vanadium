package com.gauntlet.mixin.client.gui;

import com.gauntlet.render.gui.GuiDrawCache;
import com.gauntlet.render.gui.GuiElementOrder;
import com.gauntlet.render.gui.GuiFeatures;
import com.gauntlet.render.gui.GuiItemBatchAccess;
import com.gauntlet.render.gui.GuiItemBlitCache;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.GuiItemAtlas;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.joml.Matrix3x2fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.Set;
import java.util.function.Consumer;

@Mixin(GuiRenderer.class)
abstract class GuiRendererMixin {
	@Unique private final GuiItemBlitCache gauntlet$itemBlits = new GuiItemBlitCache();
	@Unique private final GuiDrawCache gauntlet$guiDraws = new GuiDrawCache();

	@Redirect(
		method = "clearUnusedOversizedItemRenderers",
		at = @At(value = "INVOKE", target = "Ljava/util/Set;iterator()Ljava/util/Iterator;")
	)
	@SuppressWarnings({"rawtypes", "unchecked"})
	private Iterator gauntlet$skipEmptyOversizedIterator(Set entries) {
		return entries.isEmpty() ? Collections.emptyIterator() : entries.iterator();
	}

	@WrapOperation(method = "prepareItemElements", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/state/gui/GuiRenderState;forEachItem(Ljava/util/function/Consumer;)V",
		ordinal = 0))
	private void gauntlet$batchItems(GuiRenderState state, Consumer<?> action, Operation<Void> original,
			@Local GuiItemAtlas atlas) {
		if (!(atlas instanceof GuiItemBatchAccess batch)) {
			original.call(state, action);
			return;
		}
		batch.gauntlet$beginItems();
		if (GuiFeatures.get().itemStateCache) gauntlet$itemBlits.begin();
		try {
			original.call(state, action);
		} finally {
			gauntlet$itemBlits.end();
			batch.gauntlet$endItems();
		}
	}

	@Redirect(method = "submitBlitFromItemAtlas",
		at = @At(value = "NEW", target = "net/minecraft/client/renderer/state/gui/BlitRenderState"), require = 0)
	private BlitRenderState gauntlet$reuseItemBlit(@Coerce Object pipeline, TextureSetup texture,
			Matrix3x2fc pose, int x0, int y0, int x1, int y1, float u0, float u1, float v0, float v1,
			int color, ScreenRectangle clip, ScreenRectangle bounds) {
		return gauntlet$itemBlits.create(pipeline, texture, pose, x0, y0, x1, y1, u0, u1, v0, v1, color, clip, bounds);
	}

	@Inject(method = "prepare", at = @At("HEAD"))
	private void gauntlet$beginGuiDraws(CallbackInfo ci) {
		gauntlet$guiDraws.begin();
	}

	@Inject(method = "prepare", at = @At("RETURN"))
	private void gauntlet$endGuiDraws(CallbackInfo ci) {
		gauntlet$guiDraws.end();
	}

	@Redirect(
		method = "addElementToMesh",
		at = @At(value = "NEW", target = "net/minecraft/client/gui/render/GuiRenderer$Draw"),
		require = 0
	)
	private GuiRenderer.Draw gauntlet$reuseGuiDraw(
		StagedVertexBuffer.Draw draw,
		@Coerce Object pipeline,
		TextureSetup texture,
		ScreenRectangle scissor
	) {
		return gauntlet$guiDraws.create(draw, pipeline, texture, scissor);
	}

	@ModifyArg(
		method = "prepare",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/state/gui/GuiRenderState;sortElements(Ljava/util/Comparator;)V"),
		index = 0
	)
	private Comparator<GuiElementRenderState> gauntlet$unboxedElementOrder(Comparator<GuiElementRenderState> vanilla) {
		return GuiFeatures.get().skipTextSortWork ? GuiElementOrder.INSTANCE : vanilla;
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void gauntlet$clearCachesOnClose(CallbackInfo ci) {
		gauntlet$guiDraws.clear();
		gauntlet$itemBlits.clear();
	}
}
