package com.vanadium.mixin.client.visuals;

import com.vanadium.visuals.ItemDynamicLightAccess;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Item.class)
abstract class ItemDynamicLightCacheMixin implements ItemDynamicLightAccess {
	@Unique private int vanadium$dynamicLight = -1;

	@Override
	public int vanadium$getDynamicLight() {
		return vanadium$dynamicLight;
	}

	@Override
	public void vanadium$setDynamicLight(int level) {
		vanadium$dynamicLight = level;
	}
}
