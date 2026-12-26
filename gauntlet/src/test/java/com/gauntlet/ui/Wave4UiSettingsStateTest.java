package com.gauntlet.ui;

import com.gauntlet.core.config.GauntletConfig;
import com.gauntlet.render.backend.VulkanModernCapabilities;
import com.gauntlet.render.backend.VulkanModernCapabilities.PresentMode;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class Wave4UiSettingsStateTest {
	@Test
	void tearFreeToggleTracksSurfaceChangesWithoutLosingThePreference() {
		PresentMode original = VulkanModernCapabilities.presentMode();
		boolean mailbox = VulkanModernCapabilities.canSwitchMailbox();
		boolean fallback = VulkanModernCapabilities.canSwitchTearFree();
		try {
			var config = new GauntletConfig();
			config.backendVulkanTearFreeUncapped = true;
			var row = SettingsTab.tearFreeFallback(config);
			VulkanModernCapabilities.setPresentMode(PresentMode.UNKNOWN);
			assertFalse(row.enabled());
			VulkanModernCapabilities.setPresentMode(PresentMode.MAILBOX, true, false);
			assertFalse(row.enabled());
			VulkanModernCapabilities.setPresentMode(PresentMode.FIFO_LATEST_READY, false, false);
			assertFalse(row.enabled(), "VSync on");
			VulkanModernCapabilities.setPresentMode(PresentMode.IMMEDIATE, false, true);
			assertTrue(row.enabled());
			VulkanModernCapabilities.setPresentMode(PresentMode.FIFO_LATEST_READY, false, true);
			assertTrue(row.enabled(), "can switch back to Immediate");
			assertTrue(config.backendVulkanTearFreeUncapped);
		} finally {
			VulkanModernCapabilities.setPresentMode(original, mailbox, fallback);
		}
	}

	@Test
	void presentModeLabelsCoverBothPreferencesAndTheImmediateStatus() throws Exception {
		try (var stream = getClass().getResourceAsStream("/assets/gauntlet/lang/en_us.json")) {
			assertNotNull(stream);
			var lang = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
			assertTrue(lang.has("gauntlet.option.backendVulkanMailboxUncapped"));
			assertTrue(lang.has("gauntlet.option.backendVulkanTearFreeUncapped"));
			assertTrue(lang.has("gauntlet.present.immediate"));
			assertFalse(lang.has("gauntlet.present.latest"));
		}
	}

	@Test
	void everyRestartGatedFieldExistsAndIsDetectedBothWays() {
		GauntletConfig startup = new GauntletConfig();
		for (String field : GauntletSettingsScreen.RestartGate.RESTART_REQUIRED_FIELDS) {
			GauntletConfig current = new GauntletConfig();
			assertDoesNotThrow(() -> GauntletConfig.class.getField(field), field);
			try {
				var f = GauntletConfig.class.getField(field);
				f.setBoolean(current, !f.getBoolean(startup));
			} catch (ReflectiveOperationException e) {
				fail(e);
			}
			assertEquals(List.of(field), GauntletSettingsScreen.RestartGate.changed(startup, current), field);
		}
		// The startup snapshot keeps every gated value, so an unchanged config needs no restart.
		assertEquals(List.of(), GauntletSettingsScreen.RestartGate.changed(GauntletSettingsScreen.RestartGate.copyGated(startup), startup));
	}

	@Test
	void liveFieldsNeverAskForRestart() {
		GauntletConfig startup = new GauntletConfig();
		GauntletConfig current = new GauntletConfig();
		current.visualSmoothFog = !startup.visualSmoothFog;
		current.terrainFogOcclusion = !startup.terrainFogOcclusion;
		current.framePacerEnabled = !startup.framePacerEnabled;
		assertTrue(GauntletSettingsScreen.RestartGate.changed(startup, current).isEmpty());
		assertTrue(GauntletSettingsScreen.RestartGate.requiresRestart("terrainEngineEnabled"));
		assertTrue(GauntletSettingsScreen.RestartGate.requiresRestart("terrainVulkanMeshShaders"));
		assertFalse(GauntletSettingsScreen.RestartGate.requiresRestart("visualDynamicLights"));
	}

	@Test
	void shaderReloadOnlyForChangesThatNeedIt() {
		GauntletConfig cfg = new GauntletConfig();
		cfg.visualHeldWorldLight = true;
		var applied = GauntletSettingsScreen.ShaderSettings.from(cfg);

		cfg.visualHeldWorldLight = false;
		assertFalse(GauntletSettingsScreen.ShaderSettings.needsReload(applied, GauntletSettingsScreen.ShaderSettings.from(cfg), false),
			"turning held light off is live");

		var appliedOff = GauntletSettingsScreen.ShaderSettings.from(cfg);
		cfg.visualHeldWorldLight = true;
		var on = GauntletSettingsScreen.ShaderSettings.from(cfg);
		assertTrue(GauntletSettingsScreen.ShaderSettings.needsReload(appliedOff, on, false));
		assertFalse(GauntletSettingsScreen.ShaderSettings.needsReload(appliedOff, on, true), "mesh shaders switch modules live");

		cfg.visualSmoothFog = !cfg.visualSmoothFog;
		assertTrue(GauntletSettingsScreen.ShaderSettings.needsReload(on, GauntletSettingsScreen.ShaderSettings.from(cfg), true));
		cfg.visualSmoothFog = !cfg.visualSmoothFog;
		cfg.visualDitherStrength += 0.25f;
		assertTrue(GauntletSettingsScreen.ShaderSettings.needsReload(on, GauntletSettingsScreen.ShaderSettings.from(cfg), false));
	}

	/**
	 * {@link GauntletSettingsScreen.RestartGate#required} is the single source of truth: a changed
	 * restart-gated field asks for a restart unless it is the HUD cache another mod blocks, and the
	 * stood-down HUD cache mixin still catches its opt-in flip.
	 */
	@Test
	void hudCacheRestartGateHasASingleSourceOfTruth() throws ReflectiveOperationException {
		GauntletSettingsScreen.RestartGate.capture(new GauntletConfig());
		var startupField = GauntletSettingsScreen.RestartGate.class.getDeclaredField("startupConfig");
		startupField.setAccessible(true);
		GauntletConfig originalStartup = (GauntletConfig) startupField.get(null);
		GauntletConfig cacheOnStartup = new GauntletConfig();
		cacheOnStartup.guiHudFrameCache = true;
		startupField.set(null, cacheOnStartup);
		try {
			GauntletConfig other = new GauntletConfig();
			other.terrainEngineEnabled = !other.terrainEngineEnabled;
			// Any other restart-gated change asks for a restart regardless of the HUD cache state.
			assertTrue(GauntletSettingsScreen.RestartGate.required(other, null, true));
			assertTrue(GauntletSettingsScreen.RestartGate.required(other, null, false));

			GauntletConfig hudOn = new GauntletConfig();
			hudOn.guiHudFrameCache = true;
			// With startup pinned to cache-on, no field changed, isolating the stood-down term:
			// its mixin stood down at startup for config reasons, so opting in needs a restart...
			assertTrue(GauntletSettingsScreen.RestartGate.required(hudOn, "config", false));
			// ...unless another mod blocks the cache, in which case flipping it changes nothing.
			assertFalse(GauntletSettingsScreen.RestartGate.required(hudOn, "config", true));
			// With the mixin applied, the same unchanged config does not restart.
			assertFalse(GauntletSettingsScreen.RestartGate.required(hudOn, null, false));

			// Back to the normal boot, where the cache starts off and stays off.
			startupField.set(null, new GauntletConfig());
			assertFalse(GauntletSettingsScreen.RestartGate.required(new GauntletConfig(), "config", false));
			// Opting in now changes a restart-gated field: a restart is asked for unless blocked.
			assertTrue(GauntletSettingsScreen.RestartGate.required(hudOn, "config", false));
			assertFalse(GauntletSettingsScreen.RestartGate.required(hudOn, "config", true));
		} finally {
			startupField.set(null, originalStartup);
		}
	}
}
