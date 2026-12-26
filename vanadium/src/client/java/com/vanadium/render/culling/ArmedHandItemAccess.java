package com.vanadium.render.culling;

import net.minecraft.client.renderer.item.ItemStackRenderState;

/**
 * Bridge on {@code ArmedEntityRenderState} to lazily materialize mutable hand item states when an
 * entity actually holds a non-empty item in that hand.
 */
public interface ArmedHandItemAccess {
	ItemStackRenderState vanadium$ensureMutableRightHandItem();

	ItemStackRenderState vanadium$ensureMutableLeftHandItem();
}
