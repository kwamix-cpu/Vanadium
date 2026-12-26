package com.gauntlet.render.gui;

import java.util.List;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;

/** Exposes package-private {@code GuiRenderState$Node} links, intersection tests, and layer lists. */
public interface GuiRenderStateNodeAccess {
	void gauntlet$resetNode();
	void gauntlet$bindLayerIndex(GuiLayerIndex index);
	Object gauntlet$up();
	Object gauntlet$parent();
	boolean gauntlet$intersectsNode(int left, int top, int right, int bottom, GuiLayerIndex fallbackIndex);
	List<GuiElementRenderState> gauntlet$elementStates();
	List<GuiElementRenderState> gauntlet$glyphStates();
	List<GuiItemRenderState> gauntlet$itemStates();
	List<GuiTextRenderState> gauntlet$textStates();
	List<PictureInPictureRenderState> gauntlet$picturesInPictureStates();
}
