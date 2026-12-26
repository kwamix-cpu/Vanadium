package com.gauntlet.mixin.client.fastwrite;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes flat particle arrays inside {@code QuadParticleRenderState$Storage} for batched native vertex writes and direct inline particle emission. */
@Mixin(targets = "net.minecraft.client.renderer.state.level.QuadParticleRenderState$Storage")
public interface QuadParticleStorageAccess {
	@Accessor("capacity")
	int gauntlet$capacity();

	@Accessor("floatValues")
	float[] gauntlet$floatValues();

	@Accessor("intValues")
	int[] gauntlet$intValues();

	@Accessor("currentParticleIndex")
	int gauntlet$count();

	@Accessor("currentParticleIndex")
	void gauntlet$setCount(int count);

	@Invoker("grow")
	void gauntlet$grow();
}
