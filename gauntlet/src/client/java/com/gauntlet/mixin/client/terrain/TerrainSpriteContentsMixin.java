package com.gauntlet.mixin.client.terrain;

import com.gauntlet.render.terrain.AnimatedSpriteHandle;
import com.gauntlet.render.terrain.AnimationStateHandle;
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
	private int gauntlet$animId = -1;

	@Override
	public int gauntlet$animId() {
		return gauntlet$animId;
	}

	@Override
	public void gauntlet$setAnimId(int id) {
		gauntlet$animId = id;
	}

	@ModifyReturnValue(method = "createAnimationState", at = @At("RETURN"))
	private SpriteContents.@Nullable AnimationState gauntlet$linkOwner(SpriteContents.@Nullable AnimationState state) {
		if (state instanceof AnimationStateHandle handle) {
			handle.gauntlet$setOwner((SpriteContents) (Object) this);
		}
		return state;
	}
}
