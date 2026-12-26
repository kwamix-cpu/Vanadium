package com.vanadium.render.item;

import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/** Duck interface on {@code CuboidItemModelWrapper} for per-display-context cached model AABBs. */
public interface CuboidAabbCacheOwner {
	@Nullable AABB vanadium$getCachedAabb(ItemDisplayContext context);

	void vanadium$putCachedAabb(ItemDisplayContext context, AABB aabb);
}
