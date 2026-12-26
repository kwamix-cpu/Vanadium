package com.vanadium.ui;

import com.vanadium.core.config.VanadiumConfig;
import com.vanadium.render.backend.VulkanModernCapabilities;
import com.vanadium.render.backend.VulkanModernCapabilities.PresentMode;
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
			var config = new VanadiumConfig();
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
		try (var stream = getClass().getResourceAsStream("/assets/vanadium/lang/en_us.json")) {
			assertNotNull(stream);
			var lang = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
			assertTrue(lang.has("vanadium.option.backendVulkanMailboxUncapped"));
			assertTrue(lang.has("vanadium.option.backendVulkanTearFreeUncapped"));
			assertTrue(lang.has("vanadium.present.immediate"));
			assertFalse(lang.has("vanadium.present.latest"));
		}
	}

	@Test
	void everyRestartGatedFieldExistsAndIsDetectedBothWays() {
		VanadiumConfig startup = new VanadiumConfig();
		for (String field : VanadiumSettingsScreen.RestartGate.RESTART_REQUIRED_FIELDS) {
			VanadiumConfig current = new VanadiumConfig();
			assertDoesNotThrow(() -> VanadiumConfig.class.getField(field), field);
			try {
				var f = VanadiumConfig.class.getField(field);
				f.setBoolean(current, !f.getBoolean(startup));
			} catch (ReflectiveOperationException e) {
				fail(e);
			}
			assertEquals(List.of(field), VanadiumSettingsScreen.RestartGate.changed(startup, current), field);
		}
		// The startup snapshot keeps every gated value, so an unchanged config needs no restart.
		assertEquals(List.of(), VanadiumSettingsScreen.RestartGate.changed(VanadiumSettingsScreen.RestartGate.copyGated(startup), startup));
	}

	@Test
	void liveFieldsNeverAskForRestart() {
		VanadiumConfig startup = new VanadiumConfig();
		VanadiumConfig current = new VanadiumConfig();
		current.visualSmoothFog = !startup.visualSmoothFog;
		current.terrainFogOcclusion = !startup.terrainFogOcclusion;
		current.framePacerEnabled = !startup.framePacerEnabled;
		assertTrue(VanadiumSettingsScreen.RestartGate.changed(startup, current).isEmpty());
		assertTrue(VanadiumSettingsScreen.RestartGate.requiresRestart("terrainEngineEnabled"));
		assertTrue(VanadiumSettingsScreen.RestartGate.requiresRestart("terrainVulkanMeshShaders"));
		assertFalse(VanadiumSettingsScreen.RestartGate.requiresRestart("visualDynamicLights"));
	}

	@Test
	void shaderReloadOnlyForChangesThatNeedIt() {
		VanadiumConfig cfg = new VanadiumConfig();
		cfg.visualHeldWorldLight = true;
		var applied = VanadiumSettingsScreen.ShaderSettings.from(cfg);

		cfg.visualHeldWorldLight = false;
		assertFalse(VanadiumSettingsScreen.ShaderSettings.needsReload(applied, VanadiumSettingsScreen.ShaderSettings.from(cfg), false),
			"turning held light off is live");

		var appliedOff = VanadiumSettingsScreen.ShaderSettings.from(cfg);
		cfg.visualHeldWorldLight = true;
		var on = VanadiumSettingsScreen.ShaderSettings.from(cfg);
		assertTrue(VanadiumSettingsScreen.ShaderSettings.needsReload(appliedOff, on, false));
		assertFalse(VanadiumSettingsScreen.ShaderSettings.needsReload(appliedOff, on, true), "mesh shaders switch modules live");

		cfg.visualSmoothFog = !cfg.visualSmoothFog;
		assertTrue(VanadiumSettingsScreen.ShaderSettings.needsReload(on, VanadiumSettingsScreen.ShaderSettings.from(cfg), true));
		cfg.visualSmoothFog = !cfg.visualSmoothFog;
		cfg.visualDitherStrength += 0.25f;
		assertTrue(VanadiumSettingsScreen.ShaderSettings.needsReload(on, VanadiumSettingsScreen.ShaderSettings.from(cfg), false));
	}

	/**
	 * {@link VanadiumSettingsScreen.RestartGate#required} is the single source of truth: a changed
	 * restart-gated field asks for a restart unless it is the HUD cache another mod blocks, and the
	 * stood-down HUD cache mixin still catches its opt-in flip.
	 */
	@Test
	void hudCacheRestartGateHasASingleSourceOfTruth() throws ReflectiveOperationException {
		VanadiumSettingsScreen.RestartGate.capture(new VanadiumConfig());
		var startupField = VanadiumSettingsScreen.RestartGate.class.getDeclaredField("startupConfig");
		startupField.setAccessible(true);
		VanadiumConfig originalStartup = (VanadiumConfig) startupField.get(null);
		VanadiumConfig cacheOnStartup = new VanadiumConfig();
		cacheOnStartup.guiHudFrameCache = true;
		startupField.set(null, cacheOnStartup);
		try {
			VanadiumConfig other = new VanadiumConfig();
			other.terrainEngineEnabled = !other.terrainEngineEnabled;
			// Any other restart-gated change asks for a restart regardless of the HUD cache state.
			assertTrue(VanadiumSettingsScreen.RestartGate.required(other, null, true));
			assertTrue(VanadiumSettingsScreen.RestartGate.required(other, null, false));

			VanadiumConfig hudOn = new VanadiumConfig();
			hudOn.guiHudFrameCache = true;
			// With startup pinned to cache-on, no field changed, isolating the stood-down term:
			// its mixin stood down at startup for config reasons, so opting in needs a restart...
			assertTrue(VanadiumSettingsScreen.RestartGate.required(hudOn, "config", false));
			// ...unless another mod blocks the cache, in which case flipping it changes nothing.
			assertFalse(VanadiumSettingsScreen.RestartGate.required(hudOn, "config", true));
			// With the mixin applied, the same unchanged config does not restart.
			assertFalse(VanadiumSettingsScreen.RestartGate.required(hudOn, null, false));

			// Back to the normal boot, where the cache starts off and stays off.
			startupField.set(null, new VanadiumConfig());
			assertFalse(VanadiumSettingsScreen.RestartGate.required(new VanadiumConfig(), "config", false));
			// Opting in now changes a restart-gated field: a restart is asked for unless blocked.
			assertTrue(VanadiumSettingsScreen.RestartGate.required(hudOn, "config", false));
			assertFalse(VanadiumSettingsScreen.RestartGate.required(hudOn, "config", true));
		} finally {
			startupField.set(null, originalStartup);
		}
	}
}
