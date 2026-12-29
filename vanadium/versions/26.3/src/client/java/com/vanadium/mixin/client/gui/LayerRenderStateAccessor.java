package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.GuiItemLayer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.ItemQuads;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.List;

@Mixin(ItemStackRenderState.LayerRenderState.class)
abstract class LayerRenderStateAccessor implements GuiItemLayer {
	@Shadow private ItemStackRenderState.FoilType foilType;
	@Shadow private SpecialModelRenderer<Object> specialRenderer;
	@Shadow private ItemQuads quads;

	@Override public ItemStackRenderState.FoilType vanadium$foilType() { return foilType; }
	@Override public boolean vanadium$hasSpecialRenderer() { return specialRenderer != null; }
	@Override public List<BakedQuad> vanadium$guiQuads() { return quads == null ? List.of() : quads.all(); }
}
