package com.vanadium.render.gui;

import java.util.List;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;

/** Exposes package-private {@code GuiRenderState$Node} links, intersection tests, and layer lists. */
public interface GuiRenderStateNodeAccess {
	void vanadium$resetNode();
	void vanadium$bindLayerIndex(GuiLayerIndex index);
	Object vanadium$up();
	Object vanadium$parent();
	boolean vanadium$intersectsNode(int left, int top, int right, int bottom, GuiLayerIndex fallbackIndex);
	List<GuiElementRenderState> vanadium$elementStates();
	List<GuiElementRenderState> vanadium$glyphStates();
	List<GuiItemRenderState> vanadium$itemStates();
	List<GuiTextRenderState> vanadium$textStates();
	List<PictureInPictureRenderState> vanadium$picturesInPictureStates();
}
