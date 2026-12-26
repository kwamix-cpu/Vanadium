package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.GuiLayerIndex;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GuiNodeResetTest {
	@Test
	void glyphOnlyNodeNeverIntersectsAndResetDetachesEveryList() {
		var node = new GuiRenderStateNodeMixin() {};
		var index = new GuiLayerIndex();
		node.vanadium$bindLayerIndex(index);
		node.glyphStates = new ArrayList<>();
		node.glyphStates.add(null);
		assertFalse(node.vanadium$intersectsNode(-1, -1, 1, 1, index));
		node.elementStates = new ArrayList<>();
		node.itemStates = new ArrayList<>();
		node.textStates = new ArrayList<>();
		node.picturesInPictureStates = new ArrayList<>();
		node.vanadium$resetNode();
		assertNull(node.vanadium$up());
		assertNull(node.vanadium$elementStates());
		assertNull(node.vanadium$itemStates());
		assertNull(node.vanadium$textStates());
		assertNull(node.vanadium$picturesInPictureStates());
		assertNull(node.vanadium$glyphStates());
	}
}
