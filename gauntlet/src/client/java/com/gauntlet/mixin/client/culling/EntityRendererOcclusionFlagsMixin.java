package com.gauntlet.mixin.client.culling;

import com.gauntlet.render.culling.EntityOcclusionClassFlags;
import net.minecraft.client.renderer.entity.EntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityRenderer.class)
abstract class EntityRendererOcclusionFlagsMixin implements EntityOcclusionClassFlags {
	@Unique private byte gauntlet$vanillaFlag;
	@Unique private byte gauntlet$stdShadowFlag;

	@Override
	public byte gauntlet$vanillaFlag() {
		return gauntlet$vanillaFlag;
	}

	@Override
	public void gauntlet$setVanillaFlag(byte flag) {
		this.gauntlet$vanillaFlag = flag;
	}

	@Override
	public byte gauntlet$stdShadowFlag() {
		return gauntlet$stdShadowFlag;
	}

	@Override
	public void gauntlet$setStdShadowFlag(byte flag) {
		this.gauntlet$stdShadowFlag = flag;
	}
}
