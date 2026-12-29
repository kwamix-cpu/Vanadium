package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.PacedItem;
import net.minecraft.client.gui.render.DynamicAtlasAllocator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(DynamicAtlasAllocator.Slot.class)
abstract class GuiItemPositionMixin implements PacedItem {
	@Shadow private DynamicAtlasAllocator.SlotState externalState;
	@Unique private long vanadium$drawn;

	@Override
	public long vanadium$drawn() {
		return this.vanadium$drawn;
	}

	@Override
	public void vanadium$drawn(long time) {
		this.vanadium$drawn = time;
	}

	@Override
	public void vanadium$redraw() {
		this.externalState = DynamicAtlasAllocator.SlotState.STALE;
	}
}
