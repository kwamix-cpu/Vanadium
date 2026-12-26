package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.GuiAtlasSlotState;
import net.minecraft.client.gui.render.DynamicAtlasAllocator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(DynamicAtlasAllocator.Slot.class)
abstract class AtlasSlotMixin implements GuiAtlasSlotState {
	@Shadow private DynamicAtlasAllocator.SlotState externalState;
	@Shadow private boolean discardAfterFrame;

	@Unique private long vanadium$contentVersion;
	@Unique private boolean vanadium$staticFoil;
	@Unique private Object vanadium$owner;

	@Override
	public long vanadium$contentVersion() {
		return vanadium$contentVersion;
	}

	@Override
	public void vanadium$setContentVersion(long version) {
		vanadium$contentVersion = version;
	}

	@Override
	public boolean vanadium$staticFoil() {
		return vanadium$staticFoil;
	}

	@Override
	public void vanadium$setStaticFoil(boolean value) {
		vanadium$staticFoil = value;
	}

	@Override
	public void vanadium$markStale() {
		externalState = DynamicAtlasAllocator.SlotState.STALE;
	}

	@Override
	public Object vanadium$owner() {
		return vanadium$owner;
	}

	@Override
	public void vanadium$setOwner(Object key) {
		vanadium$owner = key;
		vanadium$staticFoil = false;
	}

	@Override
	public void vanadium$touch(boolean discardAfterFrame) {
		this.discardAfterFrame |= discardAfterFrame;
		externalState = DynamicAtlasAllocator.SlotState.READY;
	}
}
