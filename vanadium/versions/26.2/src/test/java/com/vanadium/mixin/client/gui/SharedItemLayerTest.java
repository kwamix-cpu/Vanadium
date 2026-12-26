package com.vanadium.mixin.client.gui;

import com.vanadium.mixin.client.item.LayerRenderStateSharedQuadsMixin;
import com.vanadium.render.fastwrite.CachedItemQuadList;
import com.vanadium.render.item.LayerSharedQuadsAccess;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;

class SharedItemLayerTest {
	// In game both mixins are on the same layer. Forward reads to the real shared
	// storage here so the GUI test also exercises the zero-copy lookup.
	private static final class Layer extends LayerRenderStateAccessor implements LayerSharedQuadsAccess {
		final LayerRenderStateSharedQuadsMixin storage = new LayerRenderStateSharedQuadsMixin() {};

		@Override public void vanadium$setSharedQuads(CachedItemQuadList quads) {
			storage.vanadium$setSharedQuads(quads);
		}

		@Override public List<BakedQuad> vanadium$renderQuads() {
			return storage.vanadium$renderQuads();
		}
	}

	@Test
	void glintClassificationSeesTheSameQuadsAsItemSubmission() {
		var layer = new Layer();
		var shared = CachedItemQuadList.of(List.of(), false);
		layer.vanadium$setSharedQuads(shared);
		assertSame(shared, layer.vanadium$guiQuads());
		assertSame(shared, layer.vanadium$renderQuads());
	}
}
