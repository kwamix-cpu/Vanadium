package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.AnimatedSpriteHandle;
import com.vanadium.render.terrain.AnimationStateHandle;
import com.vanadium.render.terrain.VisibleSpriteTracker;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderPass;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips the atlas blit of animated block sprites that no visible section, item or entity
 * uses. Animation timing still advances every tick; a skipped frame change is remembered
 * and drawn as soon as the sprite is in use again, so it never shows a wrong frame for
 * longer than one animation tick.
 */
@Mixin(SpriteContents.AnimationState.class)
public abstract class TerrainSpriteAnimationStateMixin implements AnimationStateHandle {
	@Shadow
	private boolean isDirty;

	@Unique
	private @Nullable SpriteContents vanadium$owner;
	@Unique
	private boolean vanadium$pendingUpload;

	@Override
	public void vanadium$setOwner(SpriteContents owner) {
		vanadium$owner = owner;
	}

	@ModifyReturnValue(method = "needsToDraw", at = @At("RETURN"))
	private boolean vanadium$drawOnlyWhenUsed(boolean needsToDraw) {
		SpriteContents owner = vanadium$owner;
		if (owner == null) {
			return needsToDraw;
		}
		int id = ((AnimatedSpriteHandle) owner).vanadium$animId();
		if (id < 0 || VisibleSpriteTracker.shouldAnimate(id)) {
			return needsToDraw || vanadium$pendingUpload;
		}
		if (needsToDraw) {
			vanadium$pendingUpload = true;
		}
		return false;
	}

	@Inject(method = "drawToAtlas", at = @At("HEAD"))
	private void vanadium$flushPendingUpload(RenderPass renderPass, GpuBufferSlice ubo, CallbackInfo ci) {
		if (vanadium$pendingUpload) {
			vanadium$pendingUpload = false;
			// Forces the blit branch for non-interpolated sprites; tick() clears it again.
			isDirty = true;
		}
	}
}
