package com.vanadium.mixin.common;

import java.util.List;
import net.minecraft.server.level.ServerEntityGetter;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Nearest-target search behind every mob that attacks, follows or flees. Vanilla tests every candidate,
 * including line of sight, and then drops the ones that are farther than the best so far. The distance is
 * compared first here, so the costly test only runs for candidates that could win. The winner is the same.
 */
@Mixin(value = ServerEntityGetter.class, priority = 500)
interface ServerEntityGetterNearestMixin {
	@Shadow
	ServerLevel getLevel();

	/**
	 * @author Vanadium
	 * @reason See the class comment.
	 */
	@Overwrite
	default <T extends LivingEntity> @Nullable T getNearestEntity(List<? extends T> entities, TargetingConditions conditions,
			@Nullable LivingEntity source, double x, double y, double z) {
		double best = -1.0;
		T result = null;
		for (int i = 0, size = entities.size(); i < size; i++) {
			T entity = entities.get(i);
			double distance = entity.distanceToSqr(x, y, z);
			if ((best == -1.0 || distance < best) && conditions.test(this.getLevel(), source, entity)) {
				best = distance;
				result = entity;
			}
		}
		return result;
	}
}
