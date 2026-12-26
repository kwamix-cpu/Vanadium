package com.gauntlet.render.gui;

/** Batches span one GUI item traversal or retained HUD validation. Other atlas users draw immediately. */
public interface GuiItemBatchAccess {
	void gauntlet$beginItems();
	void gauntlet$endItems();
}
