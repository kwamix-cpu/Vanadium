package com.gauntlet.mixin.client.gui;

import com.gauntlet.render.gui.GuiAtlasSlotState;
import net.minecraft.client.gui.render.DynamicAtlasAllocator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(DynamicAtlasAllocator.Slot.class)
abstract class AtlasSlotMixin implements GuiAtlasSlotState {
	@Shadow private DynamicAtlasAllocator.SlotState externalState;
	@Shadow private boolean discardAfterFrame;

	@Unique private long gauntlet$contentVersion;
	@Unique private boolean gauntlet$staticFoil;
	@Unique private Object gauntlet$owner;

	@Override
	public long gauntlet$contentVersion() {
		return gauntlet$contentVersion;
	}

	@Override
	public void gauntlet$setContentVersion(long version) {
		gauntlet$contentVersion = version;
	}

	@Override
	public boolean gauntlet$staticFoil() {
		return gauntlet$staticFoil;
	}

	@Override
	public void gauntlet$setStaticFoil(boolean value) {
		gauntlet$staticFoil = value;
	}

	@Override
	public void gauntlet$markStale() {
		externalState = DynamicAtlasAllocator.SlotState.STALE;
	}

	@Override
	public Object gauntlet$owner() {
		return gauntlet$owner;
	}

	@Override
	public void gauntlet$setOwner(Object key) {
		gauntlet$owner = key;
		gauntlet$staticFoil = false;
	}

	@Override
	public void gauntlet$touch(boolean discardAfterFrame) {
		this.discardAfterFrame |= discardAfterFrame;
		externalState = DynamicAtlasAllocator.SlotState.READY;
	}
}
