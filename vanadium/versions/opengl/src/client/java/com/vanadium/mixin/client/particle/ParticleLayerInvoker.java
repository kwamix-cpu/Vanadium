package com.vanadium.mixin.client.particle;

import net.minecraft.client.particle.SingleQuadParticle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(SingleQuadParticle.class)
public interface ParticleLayerInvoker {
	@Invoker("getLayer") SingleQuadParticle.Layer vanadium$layer();
}
