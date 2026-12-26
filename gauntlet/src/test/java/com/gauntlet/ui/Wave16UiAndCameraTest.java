package com.gauntlet.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class Wave16UiAndCameraTest {
	@Test
	void reservedFilterTokensResolveCaseInsensitively() {
		assertEquals(SettingsTab.FilterKind.MODIFIED, GauntletSettingsScreen.filterForQuery(":modified"));
		assertEquals(SettingsTab.FilterKind.MODIFIED, GauntletSettingsScreen.filterForQuery(":MODIFIED"));
		assertEquals(SettingsTab.FilterKind.RESTART, GauntletSettingsScreen.filterForQuery(":restart"));
		assertEquals(SettingsTab.FilterKind.SHADERS, GauntletSettingsScreen.filterForQuery(":shaders"));
		assertNull(GauntletSettingsScreen.filterForQuery("fog"));
		assertNull(GauntletSettingsScreen.filterForQuery(""));
		assertNull(GauntletSettingsScreen.filterForQuery(null));
	}

	@Test
	void diagnosticsReportFormatsCleanPlainTextSummary() {
		String report = SettingsTab.formatDiagnosticsReport(
			"1.8.2", "26.3", "Vulkan",
			"Windows 11 (amd64)", "25", 16, 42,
			"480", "2.08 ms", "360", "290", "3.12 ms",
			"Active (Uncapped)", "Reflex", "Off",
			"120 applied, 0 stood down, 0 failed", "None",
			"None", "Active", "Off"
		);
		assertTrue(report.contains("Gauntlet 1.8.2 (MC 26.3)"));
		assertTrue(report.contains("System: Windows 11 (amd64) | Java 25 | 16 CPU threads | 42 mods"));
		assertTrue(report.contains("Backend: Vulkan"));
		assertTrue(report.contains("FPS 480 | med 2.08 ms | 1% 360 | 0.1% 290 | p99 3.12 ms"));
		assertTrue(report.contains("Mixins: 120 applied, 0 stood down, 0 failed (Failed: None)"));
		assertTrue(report.contains("Shaders=None | DynamicLights=Active | HeldWorldLight=Off"));
	}

	@Test
	void langFileCoversWave16Keys() throws Exception {
		JsonObject lang;
		try (InputStream in = Wave16UiAndCameraTest.class.getResourceAsStream("/assets/gauntlet/lang/en_us.json")) {
			assertNotNull(in, "en_us.json must be on the test classpath");
			lang = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
		}
		for (String key : List.of(
			"gauntlet.section.camera",
			"gauntlet.action.copyReport",
			"gauntlet.action.copyReport.copied",
			"gauntlet.tooltip.copyReport",
			"gauntlet.option.visualSmoothThirdPersonCamera",
			"gauntlet.tooltip.visualSmoothThirdPersonCamera"
		)) {
			assertTrue(lang.has(key), "Missing Wave 16 translation key: " + key);
		}
	}
}
