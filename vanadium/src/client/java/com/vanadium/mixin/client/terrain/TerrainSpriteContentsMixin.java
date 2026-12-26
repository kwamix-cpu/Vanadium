package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.AnimatedSpriteHandle;
import com.vanadium.render.terrain.AnimationStateHandle;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Stores the tracker id on sprite contents and links each animation state back to its sprite. */
@Mixin(SpriteContents.class)
public abstract class TerrainSpriteContentsMixin implements AnimatedSpriteHandle {
	@Unique
	private int vanadium$animId = -1;

	@Override
	public int vanadium$animId() {
		return vanadium$animId;
	}

	@Override
	public void vanadium$setAnimId(int id) {
		vanadium$animId = id;
	}

	@ModifyReturnValue(method = "createAnimationState", at = @At("RETURN"))
	private SpriteContents.@Nullable AnimationState vanadium$linkOwner(SpriteContents.@Nullable AnimationState state) {
		if (state instanceof AnimationStateHandle handle) {
			handle.vanadium$setOwner((SpriteContents) (Object) this);
		}
		return state;
	}
}
