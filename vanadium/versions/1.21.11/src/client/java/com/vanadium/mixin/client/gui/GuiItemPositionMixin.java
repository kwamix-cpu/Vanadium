package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.PacedItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(targets = "net.minecraft.client.gui.render.GuiRenderer$AtlasPosition")
abstract class GuiItemPositionMixin implements PacedItem {
	@Unique private long vanadium$drawn;

	@Override
	public long vanadium$drawn() {
		return this.vanadium$drawn;
	}

	@Override
	public void vanadium$drawn(long time) {
		this.vanadium$drawn = time;
	}
}
