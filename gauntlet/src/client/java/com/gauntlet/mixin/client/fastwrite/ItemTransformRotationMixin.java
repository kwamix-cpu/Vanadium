package com.gauntlet.mixin.client.fastwrite;

import com.gauntlet.mixin.ClientMixinIntrospection;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.resources.model.cuboid.ItemTransform;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Every drawn item builds a quaternion that the next call consumes. */
@Mixin(ItemTransform.class)
abstract class ItemTransformRotationMixin {
	@Unique private static final Quaternionf GAUNTLET$ROTATION = new Quaternionf();
	@Unique private static int gauntlet$gate = -1;

	@Redirect(method = "apply", at = @At(value = "NEW", target = "()Lorg/joml/Quaternionf;"), require = 0)
	private Quaternionf gauntlet$reuseRotation() {
		if (!RenderSystem.isOnRenderThread()) {
			return new Quaternionf();
		}
		if (gauntlet$gate < 0) {
			// Another mod's hook could keep the quaternion.
			gauntlet$gate = ClientMixinIntrospection.hasForeignMethodHooks(PoseStack.Pose.class)
				|| ClientMixinIntrospection.hasForeignMethodHooks(ItemTransform.class) ? 0 : 1;
		}
		return gauntlet$gate == 1 ? GAUNTLET$ROTATION : new Quaternionf();
	}
}
