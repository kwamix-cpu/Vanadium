package com.vanadium.render.item;

import com.vanadium.render.fastwrite.CachedItemQuadList;
import java.util.List;
import net.minecraft.client.resources.model.geometry.BakedQuad;

/** Duck interface on 26.2 {@code ItemStackRenderState.LayerRenderState} for zero-copy shared quads. */
public interface LayerSharedQuadsAccess {
	void vanadium$setSharedQuads(CachedItemQuadList quads);
	List<BakedQuad> vanadium$renderQuads();
}
