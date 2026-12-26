package com.vanadium.mixin.client.fastwrite;

import net.minecraft.client.renderer.blockentity.ChestRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** ChestModel receives an immutable boxed lid angle for every visible chest, even at rest. */
@Mixin(ChestRenderer.class)
abstract class ChestLidMixin {
	@Unique private static final Float VANADIUM$CLOSED = 0.0f;
	@Unique private static final Float VANADIUM$OPEN = 1.0f;

	@Redirect(method = "submit", at = @At(value = "INVOKE", target = "Ljava/lang/Float;valueOf(F)Ljava/lang/Float;"))
	private Float vanadium$lidAngle(float angle) {
		if (Float.floatToRawIntBits(angle) == 0) return VANADIUM$CLOSED;
		if (angle == 1f) return VANADIUM$OPEN;
		return Float.valueOf(angle);
	}
}
