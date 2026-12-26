package com.gauntlet.ui;

import com.gauntlet.core.config.GauntletConfig;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class Wave15UiAndHudTest {
	@Test
	void hudScaleSnapsToCrispIntegerPixelRatios() {
		// AUTO targets GUI-scale-2 physical size (clamped 0.5..1.0)
		assertEquals(1.0f, DiagnosticsHud.effectiveScale(GauntletConfig.DiagnosticsHudScale.AUTO, 1), 1e-6f);
		assertEquals(1.0f, DiagnosticsHud.effectiveScale(GauntletConfig.DiagnosticsHudScale.AUTO, 2), 1e-6f);
		assertEquals(2.0f / 3.0f, DiagnosticsHud.effectiveScale(GauntletConfig.DiagnosticsHudScale.AUTO, 3), 1e-6f);
		assertEquals(0.5f, DiagnosticsHud.effectiveScale(GauntletConfig.DiagnosticsHudScale.AUTO, 4), 1e-6f);
		assertEquals(3.0f / 5.0f, DiagnosticsHud.effectiveScale(GauntletConfig.DiagnosticsHudScale.AUTO, 5), 1e-6f);

		// Explicit modes snap to exact integer physical pixel multiples
		assertEquals(1.0f, DiagnosticsHud.effectiveScale(GauntletConfig.DiagnosticsHudScale.X0_5, 1), 1e-6f);
		assertEquals(0.5f, DiagnosticsHud.effectiveScale(GauntletConfig.DiagnosticsHudScale.X0_5, 2), 1e-6f);
		assertEquals(0.5f, DiagnosticsHud.effectiveScale(GauntletConfig.DiagnosticsHudScale.X0_5, 4), 1e-6f);
		assertEquals(0.75f, DiagnosticsHud.effectiveScale(GauntletConfig.DiagnosticsHudScale.X0_75, 4), 1e-6f);
		assertEquals(1.0f, DiagnosticsHud.effectiveScale(GauntletConfig.DiagnosticsHudScale.X1, 4), 1e-6f);

		// Null mode and degenerate guiScale fail safe
		assertEquals(1.0f, DiagnosticsHud.effectiveScale(null, 0), 1e-6f);
		for (int gs = 1; gs <= 6; gs++) {
			for (GauntletConfig.DiagnosticsHudScale mode : GauntletConfig.DiagnosticsHudScale.values()) {
				float s = DiagnosticsHud.effectiveScale(mode, gs);
				assertTrue(s > 0.0f && s <= 1.0f);
				assertEquals(Math.round(s * gs), s * gs, 1e-4f,
					"Scale must map to an integer physical pixel size at guiScale=" + gs + ", mode=" + mode);
			}
		}
	}

	@Test
	void langFileCoversWave15KeysAndHasNoEdgeWhitespaceInHudStrings() throws Exception {
		JsonObject lang;
		try (InputStream in = Wave15UiAndHudTest.class.getResourceAsStream("/assets/gauntlet/lang/en_us.json")) {
			assertNotNull(in, "en_us.json must be on the test classpath");
			lang = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
		}
		for (String key : List.of(
			"gauntlet.hud.scale.auto",
			"gauntlet.hud.scale.x0_5",
			"gauntlet.hud.scale.x0_75",
			"gauntlet.hud.scale.x1",
			"gauntlet.option.diagnosticsHudScale",
			"gauntlet.tooltip.diagnosticsHudScale",
			"gauntlet.option.visualSmoothEntityLighting",
			"gauntlet.tooltip.visualSmoothEntityLighting"
		)) {
			assertTrue(lang.has(key), "Missing Wave 15 translation key: " + key);
		}
		for (Map.Entry<String, JsonElement> entry : lang.entrySet()) {
			if (entry.getKey().startsWith("gauntlet.hud.")) {
				String value = entry.getValue().getAsString();
				assertEquals(value.trim(), value,
					"HUD translation key must not carry leading/trailing layout whitespace: " + entry.getKey());
			}
		}
	}
}
