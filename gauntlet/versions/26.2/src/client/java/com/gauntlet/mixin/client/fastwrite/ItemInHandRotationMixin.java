package com.gauntlet.mixin.client.fastwrite;

import com.gauntlet.mixin.ClientMixinIntrospection;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Every held item is turned by the same two angles, each in a new quaternion. */
@Mixin(ItemInHandLayer.class)
abstract class ItemInHandRotationMixin {
	@Unique private static final Quaternionf GAUNTLET$ROTATION = new Quaternionf();
	@Unique private static int gauntlet$gate = -1;

	@Redirect(method = "submitArmWithItem", at = @At(value = "INVOKE",
		target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;"), require = 0)
	private Quaternionf gauntlet$reuseRotation(Axis axis, float degrees) {
		if ((axis == Axis.XP || axis == Axis.YP) && RenderSystem.isOnRenderThread()) {
			if (gauntlet$gate < 0) {
				// Another mod's hook could keep the quaternion.
				gauntlet$gate = ClientMixinIntrospection.hasForeignMethodHooks(PoseStack.class)
					|| ClientMixinIntrospection.hasForeignMethodHooks(PoseStack.Pose.class)
					|| ClientMixinIntrospection.hasForeignMethodHooks(Axis.class) ? 0 : 1;
			}
			if (gauntlet$gate == 1) {
				float angle = degrees * ((float) Math.PI / 180.0f);
				return axis == Axis.XP ? GAUNTLET$ROTATION.rotationX(angle) : GAUNTLET$ROTATION.rotationY(angle);
			}
		}
		return axis.rotationDegrees(degrees);
	}
}
