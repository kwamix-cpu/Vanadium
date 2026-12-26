package com.vanadium.render.gui;

/**
 * Extra per-slot state mixed into {@code DynamicAtlasAllocator.Slot}: the content version the slot was
 * last drawn at, a way to force the next lookup to redraw it, and the key the slot was allocated for.
 */
public interface GuiAtlasSlotState {
	long vanadium$contentVersion();

	void vanadium$setContentVersion(long version);

	boolean vanadium$staticFoil();
	void vanadium$setStaticFoil(boolean value);

	/** Marks a ready slot as stale so {@code GuiItemAtlas} redraws it on the current lookup. */
	void vanadium$markStale();

	/** The key the slot was last allocated for (stamped by {@code DynamicAtlasAllocator.getOrAllocate}). */
	Object vanadium$owner();

	void vanadium$setOwner(Object key);

	/** What a {@code getOrAllocate} hit does to a slot: keep it past the frame if animated, mark it ready. */
	void vanadium$touch(boolean discardAfterFrame);
}
