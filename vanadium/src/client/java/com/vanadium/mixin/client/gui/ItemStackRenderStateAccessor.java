package com.vanadium.mixin.client.gui;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemStackRenderState.class)
public interface ItemStackRenderStateAccessor {
	@Accessor("layers") ItemStackRenderState.LayerRenderState[] vanadium$layers();

	@Accessor("activeLayerCount") int vanadium$activeLayerCount();
}
