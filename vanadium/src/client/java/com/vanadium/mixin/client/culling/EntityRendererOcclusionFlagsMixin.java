package com.vanadium.mixin.client.culling;

import com.vanadium.render.culling.EntityOcclusionClassFlags;
import net.minecraft.client.renderer.entity.EntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(EntityRenderer.class)
abstract class EntityRendererOcclusionFlagsMixin implements EntityOcclusionClassFlags {
	@Unique private byte vanadium$vanillaFlag;
	@Unique private byte vanadium$stdShadowFlag;

	@Override
	public byte vanadium$vanillaFlag() {
		return vanadium$vanillaFlag;
	}

	@Override
	public void vanadium$setVanillaFlag(byte flag) {
		this.vanadium$vanillaFlag = flag;
	}

	@Override
	public byte vanadium$stdShadowFlag() {
		return vanadium$stdShadowFlag;
	}

	@Override
	public void vanadium$setStdShadowFlag(byte flag) {
		this.vanadium$stdShadowFlag = flag;
	}
}
