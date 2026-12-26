package com.gauntlet.render.gui;

import java.util.List;
import net.minecraft.client.gui.navigation.ScreenRectangle;

/** Exposes {@code GuiRenderState} stratum list and blur split index for zero-alloc retained frame matching,
 * plus the insertion point for {@link HudLayerReplay}. */
public interface GuiRenderStateAccess {
	List<?> gauntlet$strata();
	int gauntlet$firstStratumAfterBlur();
	Object gauntlet$current();
	ScreenRectangle gauntlet$lastElementBounds();
	/** Continues layering as if the last element had just been added to {@code node}. */
	void gauntlet$resume(Object node, ScreenRectangle lastBounds);
}
