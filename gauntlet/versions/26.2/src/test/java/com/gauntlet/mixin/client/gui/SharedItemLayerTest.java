package com.gauntlet.mixin.client.gui;

import com.gauntlet.mixin.client.item.LayerRenderStateSharedQuadsMixin;
import com.gauntlet.render.fastwrite.CachedItemQuadList;
import com.gauntlet.render.item.LayerSharedQuadsAccess;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;

class SharedItemLayerTest {
	// In game both mixins are on the same layer. Forward reads to the real shared
	// storage here so the GUI test also exercises the zero-copy lookup.
	private static final class Layer extends LayerRenderStateAccessor implements LayerSharedQuadsAccess {
		final LayerRenderStateSharedQuadsMixin storage = new LayerRenderStateSharedQuadsMixin() {};

		@Override public void gauntlet$setSharedQuads(CachedItemQuadList quads) {
			storage.gauntlet$setSharedQuads(quads);
		}

		@Override public List<BakedQuad> gauntlet$renderQuads() {
			return storage.gauntlet$renderQuads();
		}
	}

	@Test
	void glintClassificationSeesTheSameQuadsAsItemSubmission() {
		var layer = new Layer();
		var shared = CachedItemQuadList.of(List.of(), false);
		layer.gauntlet$setSharedQuads(shared);
		assertSame(shared, layer.gauntlet$guiQuads());
		assertSame(shared, layer.gauntlet$renderQuads());
	}
}
