package com.vanadium.mixin.common;

import com.vanadium.engine.common.GizmosTemporaryCollectionPool;
import net.minecraft.gizmos.GizmoCollector;
import net.minecraft.gizmos.Gizmos;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Supports zero-allocation reuse of {@link Gizmos.TemporaryCollection} via
 * {@link GizmosTemporaryCollectionPool}, detaching {@link #old} before parking so closed handles
 * never retain stale {@link GizmoCollector} references.
 */
@Mixin(value = Gizmos.TemporaryCollection.class, priority = 500)
abstract class GizmosTemporaryCollectionMixin implements GizmosTemporaryCollectionPool.PooledScope {
	@Shadow @Final @Mutable private @Nullable GizmoCollector old;
	@Shadow private boolean closed;

	@Override
	public void vanadium$reinit(@Nullable GizmoCollector previous) {
		this.old = previous;
		this.closed = false;
	}

	/**
	 * @author Vanadium
	 * @reason Restores the previous thread-local collector, nulls {@link #old}, and returns the
	 *         closed handle to {@link GizmosTemporaryCollectionPool}.
	 */
	@Overwrite
	public void close() {
		if (!this.closed) {
			this.closed = true;
			GizmoCollector previous = this.old;
			this.old = null;
			GizmosCollectorAccess.vanadium$collector().set(previous);
			GizmosTemporaryCollectionPool.offer(this);
		}
	}
}
