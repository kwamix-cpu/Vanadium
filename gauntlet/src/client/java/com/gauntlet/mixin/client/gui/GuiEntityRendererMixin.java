package com.gauntlet.mixin.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.render.pip.GuiEntityRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Reuses the transient {@link CameraRenderState} and {@link Quaternionf} allocated every frame by
 * {@link GuiEntityRenderer#renderToTexture}, eliminating ~12 nested heap allocations per frame
 * (camera state, two 4x4 matrices, fog data, entity camera state, and quaternions) while an
 * inventory screen or 3D entity HUD doll is open at 240+ FPS.
 */
@Mixin(GuiEntityRenderer.class)
abstract class GuiEntityRendererMixin {
	@Unique private CameraRenderState gauntlet$cameraState;
	@Unique private Quaternionf gauntlet$orientation;

	@Redirect(
		method = "renderToTexture",
		at = @At(value = "NEW", target = "()Lnet/minecraft/client/renderer/state/level/CameraRenderState;"),
		require = 0
	)
	private CameraRenderState gauntlet$reuseCameraState() {
		if (!RenderSystem.isOnRenderThread()) {
			return new CameraRenderState();
		}
		CameraRenderState state = this.gauntlet$cameraState;
		if (state == null) {
			state = new CameraRenderState();
			this.gauntlet$cameraState = state;
			this.gauntlet$orientation = state.orientation;
		} else {
			Quaternionf q = this.gauntlet$orientation;
			if (q == null) {
				q = new Quaternionf();
				this.gauntlet$orientation = q;
			}
			q.identity();
			state.orientation = q;
		}
		return state;
	}

	@Redirect(
		method = "renderToTexture",
		at = @At(value = "NEW", target = "()Lorg/joml/Quaternionf;"),
		require = 0
	)
	private Quaternionf gauntlet$reuseOrientation() {
		if (!RenderSystem.isOnRenderThread()) {
			return new Quaternionf();
		}
		Quaternionf q = this.gauntlet$orientation;
		if (q == null) {
			q = new Quaternionf();
			this.gauntlet$orientation = q;
		} else {
			q.identity();
		}
		return q;
	}
}
