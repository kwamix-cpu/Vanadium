package com.vanadium.ui;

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
		assertEquals("vanadium.ui.noModified", VanadiumSettingsScreen.emptyResultsKey(":modified"));
		assertEquals("vanadium.ui.noRestart", VanadiumSettingsScreen.emptyResultsKey(":restart"));
		assertEquals("vanadium.ui.noShaders", VanadiumSettingsScreen.emptyResultsKey(":shaders"));
		assertEquals("vanadium.ui.noResults", VanadiumSettingsScreen.emptyResultsKey("fog"));
		assertEquals("vanadium.ui.noResults", VanadiumSettingsScreen.emptyResultsKey(""));
	}

	@Test
	void emptyStateChipsExcludeActiveFilter() {
		assertEquals(List.of(":modified", ":restart", ":shaders"), VanadiumSettingsScreen.emptyStateChips("fog"));
		assertEquals(List.of(":restart", ":shaders"), VanadiumSettingsScreen.emptyStateChips(":modified"));
		assertEquals(List.of(":modified", ":shaders"), VanadiumSettingsScreen.emptyStateChips(":RESTART"));
		assertEquals(List.of(":modified", ":restart"), VanadiumSettingsScreen.emptyStateChips(":shaders"));
	}

	@Test
	void filterSuggestionCompletesPrefixOnly() {
		assertEquals("modified", VanadiumSettingsScreen.filterSuggestion(":"));
		assertEquals("odified", VanadiumSettingsScreen.filterSuggestion(":m"));
		assertEquals("estart", VanadiumSettingsScreen.filterSuggestion(":r"));
		assertEquals("haders", VanadiumSettingsScreen.filterSuggestion(":S"));
		assertNull(VanadiumSettingsScreen.filterSuggestion(":modified"));
		assertNull(VanadiumSettingsScreen.filterSuggestion(":restart"));
		assertNull(VanadiumSettingsScreen.filterSuggestion(":shaders"));
		assertNull(VanadiumSettingsScreen.filterSuggestion(":unknown"));
		assertNull(VanadiumSettingsScreen.filterSuggestion("fog"));
		assertNull(VanadiumSettingsScreen.filterSuggestion(""));
		assertNull(VanadiumSettingsScreen.filterSuggestion(null));
	}

	@Test
	void fitChipCountPreventsNarrowCardOverflow() {
		int[] widths = {58, 50, 52};
		// All three chips fit when room >= 168 (58 + 4 + 50 + 4 + 52)
		assertEquals(3, VanadiumSettingsScreen.fitChipCount(widths, 4, 200));
		assertEquals(3, VanadiumSettingsScreen.fitChipCount(widths, 4, 168));
		// Narrow 320px layout (~122px interior): fits first two chips cleanly, never spills out
		assertEquals(2, VanadiumSettingsScreen.fitChipCount(widths, 4, 122));
		// Ultra-narrow: fits one or zero
		assertEquals(1, VanadiumSettingsScreen.fitChipCount(widths, 4, 60));
		assertEquals(0, VanadiumSettingsScreen.fitChipCount(widths, 4, 40));
	}

	@Test
	void langFileCoversWave17Keys() throws Exception {
		JsonObject lang;
		try (InputStream in = Wave17UiAndFilterTest.class.getResourceAsStream("/assets/vanadium/lang/en_us.json")) {
			assertNotNull(in, "en_us.json must be on the test classpath");
			lang = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
		}
		for (String key : List.of(
			"vanadium.ui.noModified",
			"vanadium.ui.noRestart",
			"vanadium.ui.noShaders",
			"vanadium.option.visualSmoothLightmap",
			"vanadium.tooltip.visualSmoothLightmap"
		)) {
			assertTrue(lang.has(key), "Missing Wave 17 translation key: " + key);
		}
	}
}
