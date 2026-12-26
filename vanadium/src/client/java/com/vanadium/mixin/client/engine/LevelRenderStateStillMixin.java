package com.vanadium.mixin.client.engine;

import com.vanadium.render.instancing.StillModels;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderState.class)
abstract class LevelRenderStateStillMixin implements StillModels.FrameHolder {
	@Unique private final StillModels.Frame vanadium$stillModels = new StillModels.Frame();

	@Override
	public StillModels.Frame vanadium$stillModels() {
		return vanadium$stillModels;
	}

	@Inject(method = "reset", at = @At("HEAD"))
	private void vanadium$resetStill(CallbackInfo ci) {
		vanadium$stillModels.clear();
	}
}
