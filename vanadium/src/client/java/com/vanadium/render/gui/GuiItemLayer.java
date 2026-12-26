package com.vanadium.render.gui;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import java.util.List;

/** Read-only view of the active layer. Special renderers need the conservative tick refresh. */
public interface GuiItemLayer {
	ItemStackRenderState.FoilType vanadium$foilType();
	boolean vanadium$hasSpecialRenderer();
	List<BakedQuad> vanadium$guiQuads();
}
