package com.gauntlet.mixin.client.engine;

import com.gauntlet.render.engine.RenderTypeGroupResettable;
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
	@Unique private static final int GAUNTLET$MAX_POOLED_GROUPS = 8;

	@Unique private final RenderTypeFeatureRenderer.Group[] gauntlet$groupPool =
		new RenderTypeFeatureRenderer.Group[GAUNTLET$MAX_POOLED_GROUPS];
	@Unique private int gauntlet$groupPoolSize;

	@Redirect(
		method = "prepareGroup",
		at = @At(
			value = "NEW",
			target = "(Lnet/minecraft/client/renderer/StagedVertexBuffer;Z)Lnet/minecraft/client/renderer/feature/RenderTypeFeatureRenderer$Group;"
		)
	)
	private RenderTypeFeatureRenderer.Group gauntlet$acquireGroup(StagedVertexBuffer stagedBuffer, boolean canReorder) {
		int size = this.gauntlet$groupPoolSize;
		if (size > 0) {
			RenderTypeFeatureRenderer.Group reused = this.gauntlet$groupPool[--size];
			this.gauntlet$groupPool[size] = null;
			this.gauntlet$groupPoolSize = size;
			((RenderTypeGroupResettable) (Object) reused).gauntlet$reset(stagedBuffer, canReorder);
			return reused;
		}
		return new RenderTypeFeatureRenderer.Group(stagedBuffer, canReorder);
	}

	@Redirect(
		method = "finishExecute",
		at = @At(value = "INVOKE", target = "Ljava/util/List;clear()V")
	)
	@SuppressWarnings("unchecked")
	private void gauntlet$recycleGroupsOnFinish(List<RenderTypeFeatureRenderer.Group> groups) {
		int count = groups.size();
		int poolSize = this.gauntlet$groupPoolSize;
		for (int i = 0; i < count; i++) {
			RenderTypeFeatureRenderer.Group group = groups.get(i);
			if (poolSize < GAUNTLET$MAX_POOLED_GROUPS
					&& ((Object) group instanceof RenderTypeGroupResettable resettable)
					&& resettable.gauntlet$tryRelease()) {
				this.gauntlet$groupPool[poolSize++] = group;
			}
		}
		this.gauntlet$groupPoolSize = poolSize;
		groups.clear();
	}
}
