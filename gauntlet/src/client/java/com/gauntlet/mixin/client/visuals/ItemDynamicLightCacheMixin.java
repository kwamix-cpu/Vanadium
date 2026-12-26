package com.gauntlet.mixin.client.visuals;

import com.gauntlet.visuals.ItemDynamicLightAccess;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Item.class)
abstract class ItemDynamicLightCacheMixin implements ItemDynamicLightAccess {
	@Unique private int gauntlet$dynamicLight = -1;

	@Override
	public int gauntlet$getDynamicLight() {
		return gauntlet$dynamicLight;
	}

	@Override
	public void gauntlet$setDynamicLight(int level) {
		gauntlet$dynamicLight = level;
	}
}
