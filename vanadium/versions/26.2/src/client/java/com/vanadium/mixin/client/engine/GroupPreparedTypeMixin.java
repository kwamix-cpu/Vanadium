package com.vanadium.mixin.client.engine;

import com.vanadium.render.engine.RenderTypeGroupResettable;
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
	@Unique private static final int VANADIUM$KEPT = 4;
	@Shadow @Final private List<PreparedRenderType> drawRenderTypes;
	@Unique private final RenderType[] vanadium$types = new RenderType[VANADIUM$KEPT];
	@Unique private final PreparedRenderType[] vanadium$prepared = new PreparedRenderType[VANADIUM$KEPT];
	@Unique private final Matrix4f vanadium$modelView = new Matrix4f();
	@Unique private int vanadium$next;

	@Redirect(method = "getOrAddDraw", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/rendertype/RenderType;prepare()Lnet/minecraft/client/renderer/rendertype/PreparedRenderType;"))
	private PreparedRenderType vanadium$prepareOnce(RenderType type) {
		if (drawRenderTypes.isEmpty()) {
			// The group is reused for another frame.
			vanadium$forgetPrepared();
		}
		if (type.state.textureTransform != TextureTransform.DEFAULT_TEXTURING
				|| RenderSystem.getScissorStateForRenderTypeDraws().enabled()) {
			return type.prepare();
		}
		Matrix4f modelView = RenderSystem.getModelViewStack();
		if (!vanadium$modelView.equals(modelView)) {
			vanadium$modelView.set(modelView);
			java.util.Arrays.fill(vanadium$types, null);
		}
		for (int i = 0; i < VANADIUM$KEPT; i++) {
			if (vanadium$types[i] == type && !vanadium$prepared[i].scissorState().enabled()) return vanadium$prepared[i];
		}
		PreparedRenderType prepared = type.prepare();
		vanadium$types[vanadium$next] = type;
		vanadium$prepared[vanadium$next] = prepared;
		vanadium$next = (vanadium$next + 1) % VANADIUM$KEPT;
		return prepared;
	}

	@Override
	public void vanadium$forgetPrepared() {
		java.util.Arrays.fill(vanadium$types, null);
		java.util.Arrays.fill(vanadium$prepared, null);
		vanadium$next = 0;
	}
}
