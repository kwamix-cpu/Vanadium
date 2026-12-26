package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import net.minecraft.client.gui.screens.LoadingOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/** A resource reload that is done does not have to stay on screen for a full second. */
@Mixin(LoadingOverlay.class)
abstract class ReloadWaitMixin {
	@ModifyConstant(method = "isReadyToFadeOut", constant = @Constant(longValue = 1000L))
	private long vanadium$minimumTime(long duration) {
		return VanadiumCommon.config().loadingNonBlockingReload ? 0L : duration;
	}
}
