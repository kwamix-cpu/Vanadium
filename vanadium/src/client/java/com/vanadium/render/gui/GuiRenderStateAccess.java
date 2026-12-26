package com.vanadium.render.gui;

import java.util.List;
import net.minecraft.client.gui.navigation.ScreenRectangle;

/** Exposes {@code GuiRenderState} stratum list and blur split index for zero-alloc retained frame matching,
 * plus the insertion point for {@link HudLayerReplay}. */
public interface GuiRenderStateAccess {
	List<?> vanadium$strata();
	int vanadium$firstStratumAfterBlur();
	Object vanadium$current();
	ScreenRectangle vanadium$lastElementBounds();
	/** Continues layering as if the last element had just been added to {@code node}. */
	void vanadium$resume(Object node, ScreenRectangle lastBounds);
}
