package com.gauntlet.render.terrain;

import com.gauntlet.core.terrain.RotatingGridMath;
import net.minecraft.client.RotatingSectionStorage;
import org.jspecify.annotations.Nullable;

/**
 * Direct render-thread read access to {@code RotatingSectionStorage}'s flat value array and
 * immutable window snapshot for hoisted clean-section pre-scans in {@code SectionUpdateTracker}.
 */
public interface RotatingSectionStorageFastAccess {
	RotatingSectionStorage.Value @Nullable [] gauntlet$values();

	RotatingGridMath.@Nullable WindowState gauntlet$window();

	int gauntlet$minY();

	int gauntlet$gridY();

	int gauntlet$gridXZ();
}
