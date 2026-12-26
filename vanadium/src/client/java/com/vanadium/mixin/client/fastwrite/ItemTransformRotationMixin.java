package com.vanadium.mixin.client.fastwrite;

import com.vanadium.mixin.ClientMixinIntrospection;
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
	@Unique private static final Quaternionf VANADIUM$ROTATION = new Quaternionf();
	@Unique private static int vanadium$gate = -1;

	@Redirect(method = "apply", at = @At(value = "NEW", target = "()Lorg/joml/Quaternionf;"), require = 0)
	private Quaternionf vanadium$reuseRotation() {
		if (!RenderSystem.isOnRenderThread()) {
			return new Quaternionf();
		}
		if (vanadium$gate < 0) {
			// Another mod's hook could keep the quaternion.
			vanadium$gate = ClientMixinIntrospection.hasForeignMethodHooks(PoseStack.Pose.class)
				|| ClientMixinIntrospection.hasForeignMethodHooks(ItemTransform.class) ? 0 : 1;
		}
		return vanadium$gate == 1 ? VANADIUM$ROTATION : new Quaternionf();
	}
}
