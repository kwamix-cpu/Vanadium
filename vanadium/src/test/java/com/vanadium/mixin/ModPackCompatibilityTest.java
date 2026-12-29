package com.vanadium.mixin;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ModPackCompatibilityTest {
	private static final String[] CONFIGS = {"vanadium.mixins.json", "vanadium.client.mixins.json",
		"vanadium.client.versioned.mixins.json", "vanadium.worldgen.mixins.json"};

	private static VanadiumClientMixinPlugin plugin() {
		var plugin = new VanadiumClientMixinPlugin();
		plugin.onLoad("com.vanadium.mixin.client");
		return plugin;
	}

	private static boolean yields(VanadiumClientMixinPlugin plugin, String mixin, String mod) {
		return plugin.yieldRules.getOrDefault(mixin, List.of()).contains(mod);
	}

	/** A misspelled name would silently leave a clashing mixin on. */
	private static void addNames(JsonObject config, Set<String> known) {
		for (String side : new String[] {"mixins", "client", "server"}) {
			if (!config.has(side)) continue;
			config.getAsJsonArray(side).forEach(e -> known.add(e.getAsString().substring(e.getAsString().lastIndexOf('.') + 1)));
		}
	}

	@Test
	void polydiumRulesNameRealMixins() throws Exception {
		Set<String> known = new HashSet<>();
		for (String config : CONFIGS) {
			try (var in = new InputStreamReader(getClass().getResourceAsStream("/" + config), StandardCharsets.UTF_8)) {
				var json = JsonParser.parseReader(in).getAsJsonObject();
				assertTrue(json.getAsJsonObject("overwrites").get("conformVisibility").getAsBoolean(), config);
				addNames(json, known);
			}
		}
		// The rules are shared, but not every Minecraft version has every mixin.
		try (var files = Files.walk(Path.of("versions"))) {
			for (Path config : files.filter(f -> f.toString().endsWith(".mixins.json") && f.toString().contains("resources")).toList()) {
				addNames(JsonParser.parseString(Files.readString(config)).getAsJsonObject(), known);
			}
		}
		var client = plugin();
		var common = new VanadiumCommonMixinPlugin();
		common.onLoad("com.vanadium.mixin");
		for (var rules : List.of(client.yieldRules, common.yieldRules)) {
			rules.forEach((name, mods) -> {
				if (mods.equals(List.of("polydium"))) assertTrue(known.contains(name), name);
			});
		}
	}

	/** Each of these crashed a real mod pack. */
	@Test
	void clashingMixinsStandDown() {
		var plugin = plugin();
		for (String name : new String[] {"VulkanGpuSurfaceMixin", "GlobalSettingsUniformMixin", "EntityRenderStateShadowPoolMixin",
				"StagedVertexBufferDrawMixin", "VulkanRenderPassMixin", "ModelResetPoseFastMixin"}) {
			assertTrue(yields(plugin, name, "polydium"), name);
		}
		assertTrue(yields(plugin, "BoundTickingBlockEntityMixin", "lithium"));
	}

	/** The terrain engine reads through these, so it needs them wherever it runs itself. */
	@Test
	void terrainEngineKeepsRunningBesideOtherMods() {
		var plugin = plugin();
		for (String name : new String[] {"SingleVariantPartAccessor", "WeightedVariantListAccessor", "MultiPartChildrenAccessor"}) {
			assertNull(plugin.yieldRules.get(name), name);
		}
		for (String name : new String[] {"TerrainSectionCompilerMixin", "QuadCollectionMeshMixin", "TerrainLevelRendererChunkBatchMixin"}) {
			assertFalse(yields(plugin, name, "polydium"), name);
			assertFalse(yields(plugin, name, "immediatelyfast"), name);
		}
	}

	/** Held items and name tags cost a lot in a crowd of mobs, and neither mod replaces how they are written. */
	@Test
	void itemWritersKeepRunningBesideOtherMods() {
		var plugin = plugin();
		for (String name : new String[] {"ItemFeatureRendererFastMixin", "BufferBuilderFastWriteMixin", "BufferBuilderAccess",
				"ByteBufferBuilderAccess", "PoseStackPoseAccess", "BlockModelFeatureRendererFastMixin",
				"BakedSheetGlyphAccess", "BakedSheetGlyphFastWriteMixin", "GlyphEffectAccess"}) {
			assertFalse(yields(plugin, name, "polydium"), name);
			assertFalse(yields(plugin, name, "immediatelyfast"), name);
			assertTrue(yields(plugin, name, "sodium"), name);
		}
	}

	/** ImmediatelyFast only allows draws to be reordered. Mobs cost twice as much without these. */
	@Test
	void modelInstancingKeepsRunningBesideImmediatelyFast() {
		var plugin = plugin();
		for (String name : new String[] {"PreparedFrameAccessor", "FeatureRenderDispatcherInstancingMixin", "ModelFeatureRendererInstancingMixin",
				"RenderTypeFeatureRendererInstancingMixin", "FeatureRenderDispatcherModelsMixin"}) {
			assertFalse(yields(plugin, name, "immediatelyfast"), name);
			assertTrue(yields(plugin, name, "polydium"), name);
		}
	}

	/** Neither mod keeps laid-out text or skips whole HUD frames. HudPacer asks Gnetum before it skips. */
	@Test
	void keptTextAndHudKeepRunningBesideImmediatelyFastAndGnetum() {
		var plugin = plugin();
		for (String name : new String[] {"FontPreparedTextBuilderMixin", "NameTagFeatureRendererCacheMixin", "NameTagWidthMixin",
				"TextFeatureRendererCacheMixin", "GameRendererHudPaceMixin", "GuiRendererHudPaceMixin", "GuiRendererRetainedFrameMixin"}) {
			assertFalse(yields(plugin, name, "immediatelyfast"), name);
			assertFalse(yields(plugin, name, "gnetum"), name);
			assertTrue(yields(plugin, name, "polydium"), name);
			assertTrue(yields(plugin, name, "modernui"), name);
		}
	}
}
