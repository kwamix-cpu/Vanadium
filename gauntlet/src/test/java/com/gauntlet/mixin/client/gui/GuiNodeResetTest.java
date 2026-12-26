package com.gauntlet.mixin.client.gui;

import com.gauntlet.render.gui.GuiLayerIndex;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GuiNodeResetTest {
	@Test
	void glyphOnlyNodeNeverIntersectsAndResetDetachesEveryList() {
		var node = new GuiRenderStateNodeMixin() {};
		var index = new GuiLayerIndex();
		node.gauntlet$bindLayerIndex(index);
		node.glyphStates = new ArrayList<>();
		node.glyphStates.add(null);
		assertFalse(node.gauntlet$intersectsNode(-1, -1, 1, 1, index));
		node.elementStates = new ArrayList<>();
		node.itemStates = new ArrayList<>();
		node.textStates = new ArrayList<>();
		node.picturesInPictureStates = new ArrayList<>();
		node.gauntlet$resetNode();
		assertNull(node.gauntlet$up());
		assertNull(node.gauntlet$elementStates());
		assertNull(node.gauntlet$itemStates());
		assertNull(node.gauntlet$textStates());
		assertNull(node.gauntlet$picturesInPictureStates());
		assertNull(node.gauntlet$glyphStates());
	}
}
