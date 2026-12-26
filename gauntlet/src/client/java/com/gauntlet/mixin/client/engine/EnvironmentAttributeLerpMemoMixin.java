package com.gauntlet.mixin.client.engine;

import net.minecraft.world.attribute.LerpFunction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Fog, sky and extraction read the same environment attributes several times per frame, and
 * each read lerps the tick values again, boxing a new {@code Float} or {@code Integer}. The lerp
 * is a pure function of the partial tick and the two tick values, which only change in
 * {@code tick()}, so an identical call returns the previous result.
 */
@Mixin(targets = "net.minecraft.world.attribute.EnvironmentAttributeProbe$ValueProbe")
abstract class EnvironmentAttributeLerpMemoMixin {
	@Unique private boolean gauntlet$memoValid;
	@Unique private int gauntlet$memoTickBits;
	@Unique private Object gauntlet$memoLast;
	@Unique private Object gauntlet$memoNew;
	@Unique private Object gauntlet$memoResult;

	@SuppressWarnings({"unchecked", "rawtypes"})
	@Redirect(method = "get", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/attribute/LerpFunction;apply(FLjava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"))
	private Object gauntlet$memoLerp(LerpFunction function, float partialTick, Object lastValue, Object newValue) {
		int bits = Float.floatToRawIntBits(partialTick);
		if (gauntlet$memoValid && bits == gauntlet$memoTickBits
			&& lastValue == gauntlet$memoLast && newValue == gauntlet$memoNew) {
			return gauntlet$memoResult;
		}
		Object result = function.apply(partialTick, lastValue, newValue);
		gauntlet$memoTickBits = bits;
		gauntlet$memoLast = lastValue;
		gauntlet$memoNew = newValue;
		gauntlet$memoResult = result;
		gauntlet$memoValid = true;
		return result;
	}
}
