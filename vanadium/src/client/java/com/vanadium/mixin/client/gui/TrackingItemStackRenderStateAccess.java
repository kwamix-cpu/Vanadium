package com.vanadium.mixin.client.gui;

import java.util.List;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(TrackingItemStackRenderState.class)
public interface TrackingItemStackRenderStateAccess {
	@Accessor("modelIdentityElements") List<Object> vanadium$modelIdentityElements();
}
