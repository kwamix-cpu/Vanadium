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
			// They write through the buffer writer, so they must stand down at least wherever it does.
			assertTrue(plugin.yieldRules.get(name).containsAll(plugin.yieldRules.get("BufferBuilderFastWriteMixin")), name);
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

	/** Particle culling and the layer cache name this accessor, and naming one that was not applied throws. */
	@Test
	void particleStorageAccessorAlwaysApplies() {
		var plugin = new VanadiumClientMixinPlugin();
		plugin.onLoad("com.vanadium.mixin.client");
		assertFalse(plugin.yieldRules.containsKey("QuadParticleStorageAccess"));
		var cfg = new VanadiumConfig();
		cfg.backendGlDispatchCache = false;
		cfg.backendVulkanDispatchCache = false;
		assertTrue(plugin.isConfigEnabled("QuadParticleStorageAccess", cfg));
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
