package com.vanadium.render.terrain;

import com.vanadium.core.terrain.RotatingGridMath;
import net.minecraft.client.RotatingSectionStorage;
import org.jspecify.annotations.Nullable;

/**
 * Direct render-thread read access to {@code RotatingSectionStorage}'s flat value array and
 * immutable window snapshot for hoisted clean-section pre-scans in {@code SectionUpdateTracker}.
 */
public interface RotatingSectionStorageFastAccess {
	RotatingSectionStorage.Value @Nullable [] vanadium$values();

	RotatingGridMath.@Nullable WindowState vanadium$window();

	int vanadium$minY();

	int vanadium$gridY();

	int vanadium$gridXZ();
}
