package com.gauntlet.mixin.client.gui;

import com.gauntlet.render.gui.GuiItemLayer;
import com.gauntlet.render.item.LayerSharedQuadsAccess;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.List;

@Mixin(ItemStackRenderState.LayerRenderState.class)
abstract class LayerRenderStateAccessor implements GuiItemLayer {
	@Shadow private ItemStackRenderState.FoilType foilType;
	@Shadow private SpecialModelRenderer<Object> specialRenderer;
	@Shadow @Final private List<BakedQuad> quads;

	@Override public ItemStackRenderState.FoilType gauntlet$foilType() { return foilType; }
	@Override public boolean gauntlet$hasSpecialRenderer() { return specialRenderer != null; }
	@Override public List<BakedQuad> gauntlet$guiQuads() {
		return this instanceof LayerSharedQuadsAccess shared ? shared.gauntlet$renderQuads() : quads;
	}
}
