package com.vanadium.render.gui;

/** Batches span one GUI item traversal or retained HUD validation. Other atlas users draw immediately. */
public interface GuiItemBatchAccess {
	void vanadium$beginItems();
	void vanadium$endItems();
}
