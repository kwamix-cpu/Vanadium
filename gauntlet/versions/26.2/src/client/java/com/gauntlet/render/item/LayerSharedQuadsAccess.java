package com.gauntlet.render.item;

import com.gauntlet.render.fastwrite.CachedItemQuadList;
import java.util.List;
import net.minecraft.client.resources.model.geometry.BakedQuad;

/** Duck interface on 26.2 {@code ItemStackRenderState.LayerRenderState} for zero-copy shared quads. */
public interface LayerSharedQuadsAccess {
	void gauntlet$setSharedQuads(CachedItemQuadList quads);
	List<BakedQuad> gauntlet$renderQuads();
}
