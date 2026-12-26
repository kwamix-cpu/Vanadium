package com.vanadium.api;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VanadiumApiTest {
	@Test
	void optionDescriptorAndSettingsBridgeContract() {
		VanadiumOptionDescriptor opt = new VanadiumOptionDescriptor(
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

		VanadiumSettingsBridge bridge = new VanadiumSettingsBridge() {
			private boolean enabled = true;
			@Override public List<VanadiumOptionDescriptor> options() { return List.of(opt); }
			@Override public boolean getBoolean(String key) { return "terrainVulkanMeshShaders".equals(key) && enabled; }
			@Override public boolean setBoolean(String key, boolean value) {
				if (!"terrainVulkanMeshShaders".equals(key)) return false;
				enabled = value;
				return true;
			}
			@Override public void save() {}
			@Override public String statusSummary() { return "Vanadium 0.1.0"; }
			@Override public boolean isVulkanMeshShaderActive() { return true; }
			@Override public String mixinHealthSummary() { return "ok"; }
		};

		VanadiumApi.register(new VanadiumApi.Service() {
			@Override public String version() { return "0.1.0"; }
			@Override public VanadiumCapabilities capabilities() { return null; }
			@Override public VanadiumVisibilityProvider visibility() { return null; }
			@Override public VanadiumShaderHooks shaders() { return null; }
			@Override public VanadiumSettingsBridge settings() { return bridge; }
		});

		assertTrue(VanadiumApi.isAvailable());
		VanadiumSettingsBridge resolved = VanadiumApi.get().orElseThrow().settings();
		assertNotNull(resolved);
		assertTrue(resolved.getBoolean("terrainVulkanMeshShaders"));
		assertTrue(resolved.setBoolean("terrainVulkanMeshShaders", false));
		assertFalse(resolved.getBoolean("terrainVulkanMeshShaders"));
		assertFalse(resolved.setBoolean("unknownKey", true));
	}
}
