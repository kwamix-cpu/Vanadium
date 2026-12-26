package com.gauntlet.mixin.client.gui;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemStackRenderState.class)
public interface ItemStackRenderStateAccessor {
	@Accessor("layers") ItemStackRenderState.LayerRenderState[] gauntlet$layers();

	@Accessor("activeLayerCount") int gauntlet$activeLayerCount();
}
