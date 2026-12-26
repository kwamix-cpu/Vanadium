package com.vanadium.mixin.client.engine;

import com.vanadium.engine.client.ClientGaussian;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The same as {@link ClientLevelGaussianMixin}, for the random source that new particles get. */
@Mixin(ParticleEngine.class)
abstract class ParticleEngineGaussianMixin {
	@Shadow @Final private RandomSource random;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$fastGaussian(CallbackInfo ci) {
		ClientGaussian.install(this.random);
	}
}
