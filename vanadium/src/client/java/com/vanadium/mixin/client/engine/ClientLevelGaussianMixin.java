package com.vanadium.mixin.client.engine;

import com.vanadium.engine.client.ClientGaussian;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Particle spread and other client effects draw from {@link com.vanadium.engine.common.ZigguratGaussian}. */
@Mixin(ClientLevel.class)
abstract class ClientLevelGaussianMixin {
	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$fastGaussian(CallbackInfo ci) {
		ClientGaussian.install(((ClientLevel) (Object) this).getRandom());
	}
}
