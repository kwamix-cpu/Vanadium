package com.gauntlet.mixin.client.engine;

import com.gauntlet.render.instancing.StillModels;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderState.class)
abstract class LevelRenderStateStillMixin implements StillModels.FrameHolder {
	@Unique private final StillModels.Frame gauntlet$stillModels = new StillModels.Frame();

	@Override
	public StillModels.Frame gauntlet$stillModels() {
		return gauntlet$stillModels;
	}

	@Inject(method = "reset", at = @At("HEAD"))
	private void gauntlet$resetStill(CallbackInfo ci) {
		gauntlet$stillModels.clear();
	}
}
