package com.gauntlet.ui;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class Wave17UiAndFilterTest {
	@Test
	void emptyResultsCopyMatchesActiveFilter() {
		assertEquals("gauntlet.ui.noModified", GauntletSettingsScreen.emptyResultsKey(":modified"));
		assertEquals("gauntlet.ui.noRestart", GauntletSettingsScreen.emptyResultsKey(":restart"));
		assertEquals("gauntlet.ui.noShaders", GauntletSettingsScreen.emptyResultsKey(":shaders"));
		assertEquals("gauntlet.ui.noResults", GauntletSettingsScreen.emptyResultsKey("fog"));
		assertEquals("gauntlet.ui.noResults", GauntletSettingsScreen.emptyResultsKey(""));
	}

	@Test
	void emptyStateChipsExcludeActiveFilter() {
		assertEquals(List.of(":modified", ":restart", ":shaders"), GauntletSettingsScreen.emptyStateChips("fog"));
		assertEquals(List.of(":restart", ":shaders"), GauntletSettingsScreen.emptyStateChips(":modified"));
		assertEquals(List.of(":modified", ":shaders"), GauntletSettingsScreen.emptyStateChips(":RESTART"));
		assertEquals(List.of(":modified", ":restart"), GauntletSettingsScreen.emptyStateChips(":shaders"));
	}

	@Test
	void filterSuggestionCompletesPrefixOnly() {
		assertEquals("modified", GauntletSettingsScreen.filterSuggestion(":"));
		assertEquals("odified", GauntletSettingsScreen.filterSuggestion(":m"));
		assertEquals("estart", GauntletSettingsScreen.filterSuggestion(":r"));
		assertEquals("haders", GauntletSettingsScreen.filterSuggestion(":S"));
		assertNull(GauntletSettingsScreen.filterSuggestion(":modified"));
		assertNull(GauntletSettingsScreen.filterSuggestion(":restart"));
		assertNull(GauntletSettingsScreen.filterSuggestion(":shaders"));
		assertNull(GauntletSettingsScreen.filterSuggestion(":unknown"));
		assertNull(GauntletSettingsScreen.filterSuggestion("fog"));
		assertNull(GauntletSettingsScreen.filterSuggestion(""));
		assertNull(GauntletSettingsScreen.filterSuggestion(null));
	}

	@Test
	void fitChipCountPreventsNarrowCardOverflow() {
		int[] widths = {58, 50, 52};
		// All three chips fit when room >= 168 (58 + 4 + 50 + 4 + 52)
		assertEquals(3, GauntletSettingsScreen.fitChipCount(widths, 4, 200));
		assertEquals(3, GauntletSettingsScreen.fitChipCount(widths, 4, 168));
		// Narrow 320px layout (~122px interior): fits first two chips cleanly, never spills out
		assertEquals(2, GauntletSettingsScreen.fitChipCount(widths, 4, 122));
		// Ultra-narrow: fits one or zero
		assertEquals(1, GauntletSettingsScreen.fitChipCount(widths, 4, 60));
		assertEquals(0, GauntletSettingsScreen.fitChipCount(widths, 4, 40));
	}

	@Test
	void langFileCoversWave17Keys() throws Exception {
		JsonObject lang;
		try (InputStream in = Wave17UiAndFilterTest.class.getResourceAsStream("/assets/gauntlet/lang/en_us.json")) {
			assertNotNull(in, "en_us.json must be on the test classpath");
			lang = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
		}
		for (String key : List.of(
			"gauntlet.ui.noModified",
			"gauntlet.ui.noRestart",
			"gauntlet.ui.noShaders",
			"gauntlet.option.visualSmoothLightmap",
			"gauntlet.tooltip.visualSmoothLightmap"
		)) {
			assertTrue(lang.has(key), "Missing Wave 17 translation key: " + key);
		}
	}
}
