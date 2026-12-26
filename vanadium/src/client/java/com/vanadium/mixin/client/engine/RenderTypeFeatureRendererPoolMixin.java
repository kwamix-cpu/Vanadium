package com.vanadium.mixin.client.engine;

import com.vanadium.render.engine.RenderTypeGroupResettable;
import java.util.List;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Recycles up to 8 {@link RenderTypeFeatureRenderer.Group} instances (and their pre-sized draw
 * lists) per feature renderer across frames, eliminating ~25 MB / 8 s of per-frame
 * {@code Group} + {@code ArrayList} allocations in both MC 26.2 and MC 26.3.
 */
@Mixin(RenderTypeFeatureRenderer.class)
abstract class RenderTypeFeatureRendererPoolMixin {
	@Unique private static final int VANADIUM$MAX_POOLED_GROUPS = 8;

	@Unique private final RenderTypeFeatureRenderer.Group[] vanadium$groupPool =
		new RenderTypeFeatureRenderer.Group[VANADIUM$MAX_POOLED_GROUPS];
	@Unique private int vanadium$groupPoolSize;

	@Redirect(
		method = "prepareGroup",
		at = @At(
			value = "NEW",
			target = "(Lnet/minecraft/client/renderer/StagedVertexBuffer;Z)Lnet/minecraft/client/renderer/feature/RenderTypeFeatureRenderer$Group;"
		)
	)
	private RenderTypeFeatureRenderer.Group vanadium$acquireGroup(StagedVertexBuffer stagedBuffer, boolean canReorder) {
		int size = this.vanadium$groupPoolSize;
		if (size > 0) {
			RenderTypeFeatureRenderer.Group reused = this.vanadium$groupPool[--size];
			this.vanadium$groupPool[size] = null;
			this.vanadium$groupPoolSize = size;
			((RenderTypeGroupResettable) (Object) reused).vanadium$reset(stagedBuffer, canReorder);
			return reused;
		}
		return new RenderTypeFeatureRenderer.Group(stagedBuffer, canReorder);
	}

	@Redirect(
		method = "finishExecute",
		at = @At(value = "INVOKE", target = "Ljava/util/List;clear()V")
	)
	@SuppressWarnings("unchecked")
	private void vanadium$recycleGroupsOnFinish(List<RenderTypeFeatureRenderer.Group> groups) {
		int count = groups.size();
		int poolSize = this.vanadium$groupPoolSize;
		for (int i = 0; i < count; i++) {
			RenderTypeFeatureRenderer.Group group = groups.get(i);
			if (poolSize < VANADIUM$MAX_POOLED_GROUPS
					&& ((Object) group instanceof RenderTypeGroupResettable resettable)
					&& resettable.vanadium$tryRelease()) {
				this.vanadium$groupPool[poolSize++] = group;
			}
		}
		this.vanadium$groupPoolSize = poolSize;
		groups.clear();
	}
}
