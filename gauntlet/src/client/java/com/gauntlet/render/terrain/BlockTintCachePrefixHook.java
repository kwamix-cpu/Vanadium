package com.gauntlet.render.terrain;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ColorResolver;

/**
 * Duck interface binding a {@code BlockTintCache} to its owning {@link ClientLevel} and
 * {@link ColorResolver} so cache misses can populate an entire 16x16 Y-slice in O(1) per block
 * via {@link com.gauntlet.core.terrain.BiomePrefixBlender}.
 */
public interface BlockTintCachePrefixHook {
	void gauntlet$bind(ClientLevel level, ColorResolver resolver);
}
