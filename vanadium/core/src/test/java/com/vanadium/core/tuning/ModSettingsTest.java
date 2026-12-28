package com.vanadium.core.tuning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class ModSettingsTest {
	private static final String BAD = "# enable_toast_optimizations: false\nenable_toast_optimizations: false\nshow_f3_text: false\n";
	private static final String GNETUM = "{\"enabled\":{\"value\":\"OFF\"},\"numberOfPasses\":3,\"map\":{\"hand\":{\"enabled\":{\"value\":\"OFF\"}}}}";
	private static final String PARTICLES = "version = 1\ncullingBehavior = \"NO_CULLING\"\n";

	@Test
	void changesOnlyWhatCostsFramesAndUndoesIt(@TempDir Path dir) throws Exception {
		Files.writeString(dir.resolve("badoptimizations.txt"), BAD);
		Files.writeString(dir.resolve("gnetum.json"), GNETUM);
		Files.writeString(dir.resolve("particle_core_config.toml"), PARTICLES);
		Files.writeString(dir.resolve("immediatelyfast.json"), "{\"enhanced_batching\":false,\"map_atlas_size\":2048}");
		ModSettings settings = new ModSettings(dir, mod -> true);
		assertFalse(settings.canUndo());
		assertEquals(List.of("enable_toast_optimizations", "enhanced_batching", "enabled.value", "cullingBehavior"),
			settings.changes().stream().map(change -> change.rule().key()).toList());

		assertEquals(4, settings.apply(settings.changes()));
		assertTrue(settings.changes().isEmpty());
		assertEquals("# enable_toast_optimizations: false\nenable_toast_optimizations: true\nshow_f3_text: false\n",
			Files.readString(dir.resolve("badoptimizations.txt")));
		String gnetum = Files.readString(dir.resolve("gnetum.json")).replaceAll("\\s", "");
		assertEquals(GNETUM.replaceFirst("OFF", "ON"), gnetum, "only the main switch");
		assertTrue(Files.readString(dir.resolve("immediatelyfast.json")).contains("\"enhanced_batching\": true"));

		// The player's own later edit stays.
		Files.writeString(dir.resolve("particle_core_config.toml"), PARTICLES.replace("NO_CULLING", "BOUNDING_BOX"));
		assertTrue(settings.canUndo());
		assertEquals(3, settings.undo());
		assertFalse(settings.canUndo());
		assertEquals(BAD, Files.readString(dir.resolve("badoptimizations.txt")));
		assertEquals(GNETUM, Files.readString(dir.resolve("gnetum.json")).replaceAll("\\s", ""));
		assertTrue(Files.readString(dir.resolve("immediatelyfast.json")).contains("\"enhanced_batching\": false"));
		assertTrue(Files.readString(dir.resolve("particle_core_config.toml")).contains("BOUNDING_BOX"));
	}

	@Test
	void missingBrokenAndUninstalledModsAreLeftAlone(@TempDir Path dir) throws Exception {
		Files.writeString(dir.resolve("gnetum.json"), "{broken");
		Files.writeString(dir.resolve("badoptimizations.txt"), BAD);
		ModSettings settings = new ModSettings(dir, "gnetum"::equals);
		assertTrue(settings.changes().isEmpty());
		assertEquals("{broken", Files.readString(dir.resolve("gnetum.json")));
	}
}
