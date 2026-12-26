package com.vanadium.mixin.client.engine;

import com.vanadium.render.engine.RenderTypeGroupResettable;
import com.vanadium.render.instancing.ModelInstancing;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Pre-sizes {@code RenderTypeFeatureRenderer$Group}'s {@code draws} and {@code drawRenderTypes}
 * lists to capacity 8 and exposes {@link RenderTypeGroupResettable} so
 * {@link RenderTypeFeatureRendererPoolMixin} can recycle group instances across frames. Each group
 * also carries its GPU-instanced model batches ({@link ModelInstancing.PlanHolder}).
 */
@Mixin(RenderTypeFeatureRenderer.Group.class)
abstract class RenderTypeFeatureRendererGroupFastMixin implements RenderTypeGroupResettable, ModelInstancing.PlanHolder {
	@Unique private static final int VANADIUM$MAX_RETAINED_DRAWS = 64;

	@Shadow @Final @Mutable private StagedVertexBuffer stagedBuffer;
	@Shadow @Final @Mutable private boolean canReorder;
	@Shadow @Final private List<StagedVertexBuffer.Draw> draws;
	@Shadow @Final private List<PreparedRenderType> drawRenderTypes;
	@Shadow private RenderType lastRenderType;
	@Shadow private StagedVertexBuffer.Draw lastDraw;
	@Unique private final ModelInstancing.Plan vanadium$instancingPlan = new ModelInstancing.Plan();

	@Redirect(
		method = "<init>",
		at = @At(value = "NEW", target = "()Ljava/util/ArrayList;")
	)
	private static ArrayList<?> vanadium$presizeGroupLists() {
		return new ArrayList<>(8);
	}

	@Override
	public ModelInstancing.Plan vanadium$instancingPlan() {
		return vanadium$instancingPlan;
	}

	@Override
	public boolean vanadium$canReorder() {
		return canReorder;
	}

	@Override
	public void vanadium$reset(StagedVertexBuffer stagedBuffer, boolean canReorder) {
		this.stagedBuffer = stagedBuffer;
		this.canReorder = canReorder;
		vanadium$instancingPlan.clear();
		if (!this.draws.isEmpty()) {
			this.draws.clear();
		}
		if (!this.drawRenderTypes.isEmpty()) {
			this.drawRenderTypes.clear();
		}
		this.lastRenderType = null;
		this.lastDraw = null;
	}

	@Override
	public boolean vanadium$tryRelease() {
		boolean retainable = this.draws.size() <= VANADIUM$MAX_RETAINED_DRAWS
			&& this.drawRenderTypes.size() <= VANADIUM$MAX_RETAINED_DRAWS;
		this.stagedBuffer = null;
		this.canReorder = false;
		vanadium$instancingPlan.clear();
		this.draws.clear();
		this.drawRenderTypes.clear();
		this.lastRenderType = null;
		this.lastDraw = null;
		vanadium$forgetPrepared();
		return retainable;
	}
}
