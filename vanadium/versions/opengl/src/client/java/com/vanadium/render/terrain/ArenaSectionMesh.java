package com.vanadium.render.terrain;

import org.jspecify.annotations.Nullable;

/** Implemented by built sections. */
public interface ArenaSectionMesh {
	SectionArena.@Nullable Slot vanadium$solid();

	SectionArena.@Nullable Slot vanadium$cutout();

	/** Whether any layer is stored by the game itself. */
	boolean vanadium$hasOwnBuffers();
}
