package com.gauntlet.mixin.client.engine;

import com.gauntlet.render.engine.RenderTypeGroupResettable;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.List;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.TextureTransform;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Names and floating text switch between a background and their letters, and each switch prepares
 * the same two render types again. Keep the last few while the camera transform and scissor stay
 * the same. Render types whose texture moves with time are always prepared.
 */
@Mixin(RenderTypeFeatureRenderer.Group.class)
abstract class GroupPreparedTypeMixin implements RenderTypeGroupResettable {
	@Unique private static final int GAUNTLET$KEPT = 4;
	@Shadow @Final private List<PreparedRenderType> drawRenderTypes;
	@Unique private final RenderType[] gauntlet$types = new RenderType[GAUNTLET$KEPT];
	@Unique private final PreparedRenderType[] gauntlet$prepared = new PreparedRenderType[GAUNTLET$KEPT];
	@Unique private final Matrix4f gauntlet$modelView = new Matrix4f();
	@Unique private int gauntlet$next;

	@Redirect(method = "getOrAddDraw", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/rendertype/RenderType;prepare()Lnet/minecraft/client/renderer/rendertype/PreparedRenderType;"))
	private PreparedRenderType gauntlet$prepareOnce(RenderType type) {
		if (drawRenderTypes.isEmpty()) {
			// The group is reused for another frame.
			gauntlet$forgetPrepared();
		}
		if (type.state.textureTransform != TextureTransform.DEFAULT_TEXTURING
				|| RenderSystem.getScissorStateForRenderTypeDraws().enabled()) {
			return type.prepare();
		}
		Matrix4f modelView = RenderSystem.getModelViewStack();
		if (!gauntlet$modelView.equals(modelView)) {
			gauntlet$modelView.set(modelView);
			java.util.Arrays.fill(gauntlet$types, null);
		}
		for (int i = 0; i < GAUNTLET$KEPT; i++) {
			if (gauntlet$types[i] == type && !gauntlet$prepared[i].scissorState().enabled()) return gauntlet$prepared[i];
		}
		PreparedRenderType prepared = type.prepare();
		gauntlet$types[gauntlet$next] = type;
		gauntlet$prepared[gauntlet$next] = prepared;
		gauntlet$next = (gauntlet$next + 1) % GAUNTLET$KEPT;
		return prepared;
	}

	@Override
	public void gauntlet$forgetPrepared() {
		java.util.Arrays.fill(gauntlet$types, null);
		java.util.Arrays.fill(gauntlet$prepared, null);
		gauntlet$next = 0;
	}
}
