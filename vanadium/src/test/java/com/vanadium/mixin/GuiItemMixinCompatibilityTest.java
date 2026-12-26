package com.vanadium.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.vanadium.core.config.VanadiumConfig;
import org.junit.jupiter.api.Test;

class GuiItemMixinCompatibilityTest {
	private static final String MAP = "PatchedDataComponentMapMixin";
	private static final String DURABILITY = "ItemStackDurabilityFastMixin";

	@Test
	void durabilityYieldsWithItsComponentCache() {
		var plugin = new VanadiumClientMixinPlugin();
		plugin.onLoad("com.vanadium.mixin.client");
		assertEquals(plugin.yieldRules.get(MAP), plugin.yieldRules.get(DURABILITY));
	}

	@Test
	void guiQuadWritersYieldWithTheBufferWriter() {
		var plugin = new VanadiumClientMixinPlugin();
		plugin.onLoad("com.vanadium.mixin.client");
		var cfg = new VanadiumConfig();
		cfg.backendGlDispatchCache = false;
		cfg.backendVulkanDispatchCache = false;
		for (String name : new String[] {"BlitRenderStateFastWriteMixin", "ColoredRectangleRenderStateFastWriteMixin"}) {
			assertEquals(plugin.yieldRules.get("BufferBuilderFastWriteMixin"), plugin.yieldRules.get(name), name);
			assertFalse(plugin.isConfigEnabled(name, cfg), name);
		}
	}

	@Test
	void disablingTheComponentCacheAlsoDisablesDurability() {
		String key = "vanadium.mixin.disable";
		String saved = System.setProperty(key, MAP);
		VanadiumClientMixinPlugin plugin;
		try {
			plugin = new VanadiumClientMixinPlugin();
		} finally {
			if (saved == null) System.clearProperty(key);
			else System.setProperty(key, saved);
		}
		assertFalse(plugin.shouldApplyMixin("net.minecraft.world.item.ItemStack",
			"com.vanadium.mixin.client.gui." + DURABILITY));
	}

	@Test
	void modelReloadStillInvalidatesGuiItemsWithMemoryOptionsOff() {
		var cfg = new VanadiumConfig();
		cfg.memoryLeakGuard = false;
		cfg.memoryDeduplicateModels = false;
		cfg.guiAnimatedItemBaking = true;
		assertTrue(new VanadiumClientMixinPlugin().isConfigEnabled("ModelManagerReloadMixin", cfg));
	}

	@Test
	void particleStorageAccessorMatchesFastWriteYieldAndConfigRules() {
		var plugin = new VanadiumClientMixinPlugin();
		plugin.onLoad("com.vanadium.mixin.client");
		assertEquals(
			plugin.yieldRules.get("QuadParticleFastWriteMixin"),
			plugin.yieldRules.get("QuadParticleStorageAccess")
		);
		var cfg = new VanadiumConfig();
		cfg.backendGlDispatchCache = false;
		cfg.backendVulkanDispatchCache = false;
		assertFalse(plugin.isConfigEnabled("QuadParticleStorageAccess", cfg));
	}

	@Test
	void stagedDrawPoolMixinsMatchDrawMixinYieldAndConfigRules() {
		var plugin = new VanadiumClientMixinPlugin();
		plugin.onLoad("com.vanadium.mixin.client");
		var cfg = new VanadiumConfig();
		cfg.backendGlDispatchCache = false;
		cfg.backendVulkanModernGpu = false;
		for (String name : new String[] {"StagedVertexBufferDrawPoolMixin", "StagedVertexBufferDrawVersionedMixin"}) {
			assertEquals(plugin.yieldRules.get("StagedVertexBufferDrawMixin"), plugin.yieldRules.get(name), name);
			assertFalse(plugin.isConfigEnabled(name, cfg), name);
		}
	}
}
