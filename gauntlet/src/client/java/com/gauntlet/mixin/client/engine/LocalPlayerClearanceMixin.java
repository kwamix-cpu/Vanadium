package com.gauntlet.mixin.client.engine;

import com.gauntlet.GauntletCommon;
import com.gauntlet.engine.client.PlayerCornerChecks;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The four corner probes in aiStep often land in just one or two block columns. */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerClearanceMixin {
	@Unique private final PlayerCornerChecks gauntlet$corners = new PlayerCornerChecks();

	@Inject(method = "aiStep", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/player/LocalPlayer;moveTowardsClosestSpace(DD)V", ordinal = 0))
	private void gauntlet$beginCorners(CallbackInfo ci) {
		if (GauntletCommon.config().engineFastCollisions) {
			gauntlet$corners.begin(((LocalPlayer) (Object) this).getBoundingBox());
		}
	}

	@Inject(method = "aiStep", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/player/LocalPlayer;moveTowardsClosestSpace(DD)V",
		ordinal = 3, shift = At.Shift.AFTER))
	private void gauntlet$endCorners(CallbackInfo ci) {
		gauntlet$corners.end();
	}

	// Only reuse negative answers to the initial query. When inside a block the
	// escape direction depends on fractional coordinates, so run every probe.
	@WrapOperation(method = "moveTowardsClosestSpace", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/player/LocalPlayer;suffocatesAt(Lnet/minecraft/core/BlockPos;)Z", ordinal = 0))
	private boolean gauntlet$checkColumn(LocalPlayer player, BlockPos pos, Operation<Boolean> original) {
		if (gauntlet$corners.knownClear(player.getBoundingBox(), pos)) return false;
		boolean blocked = original.call(player, pos);
		gauntlet$corners.record(pos, blocked);
		return blocked;
	}
}
