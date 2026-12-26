package com.gauntlet.api;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GauntletApiTest {
	@Test
	void optionDescriptorAndSettingsBridgeContract() {
		GauntletOptionDescriptor opt = new GauntletOptionDescriptor(
			"terrainVulkanMeshShaders",
			"Vulkan Mesh Shaders",
			"Single-pass VK_EXT_mesh_shader terrain renderer",
			"Terrain",
			true,
			false
		);
		assertEquals("terrainVulkanMeshShaders", opt.key());
		assertTrue(opt.value());
		assertFalse(opt.requiresRestart());

		GauntletSettingsBridge bridge = new GauntletSettingsBridge() {
			private boolean enabled = true;
			@Override public List<GauntletOptionDescriptor> options() { return List.of(opt); }
			@Override public boolean getBoolean(String key) { return "terrainVulkanMeshShaders".equals(key) && enabled; }
			@Override public boolean setBoolean(String key, boolean value) {
				if (!"terrainVulkanMeshShaders".equals(key)) return false;
				enabled = value;
				return true;
			}
			@Override public void save() {}
			@Override public String statusSummary() { return "Gauntlet 0.1.0"; }
			@Override public boolean isVulkanMeshShaderActive() { return true; }
			@Override public String mixinHealthSummary() { return "ok"; }
		};

		GauntletApi.register(new GauntletApi.Service() {
			@Override public String version() { return "0.1.0"; }
			@Override public GauntletCapabilities capabilities() { return null; }
			@Override public GauntletVisibilityProvider visibility() { return null; }
			@Override public GauntletShaderHooks shaders() { return null; }
			@Override public GauntletSettingsBridge settings() { return bridge; }
		});

		assertTrue(GauntletApi.isAvailable());
		GauntletSettingsBridge resolved = GauntletApi.get().orElseThrow().settings();
		assertNotNull(resolved);
		assertTrue(resolved.getBoolean("terrainVulkanMeshShaders"));
		assertTrue(resolved.setBoolean("terrainVulkanMeshShaders", false));
		assertFalse(resolved.getBoolean("terrainVulkanMeshShaders"));
		assertFalse(resolved.setBoolean("unknownKey", true));
	}
}
