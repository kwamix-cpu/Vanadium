package com.vanadium.ui;

import com.vanadium.render.terrain.TerrainTopology;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

final class Wave14UiAndCullingTest {
	@Test
	void langFileCoversWave14UndoCountKey() throws Exception {
		JsonObject lang;
		try (InputStream in = Wave14UiAndCullingTest.class.getResourceAsStream("/assets/vanadium/lang/en_us.json")) {
			assertNotNull(in, "en_us.json must be on the test classpath");
			lang = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
		}
		assertTrue(lang.has("vanadium.ui.undoCount"), "Missing vanadium.ui.undoCount translation key");
		assertTrue(lang.get("vanadium.ui.undoCount").getAsString().contains("%s"),
			"vanadium.ui.undoCount must format the undo step count");
	}

	@Test
	void terrainTopologyIndexReplaceIsIndependentFromStructuralTopology() {
		long topoBefore = TerrainTopology.topology();
		long idxBefore = TerrainTopology.indexReplace();

		TerrainTopology.bumpIndexReplace();
		assertEquals(topoBefore, TerrainTopology.topology(),
			"Index-only translucent re-sort must not bump structural topology");
		assertEquals(idxBefore + 1L, TerrainTopology.indexReplace());

		TerrainTopology.bumpTopology();
		assertEquals(topoBefore + 1L, TerrainTopology.topology());
		assertEquals(idxBefore + 1L, TerrainTopology.indexReplace());
	}
}
