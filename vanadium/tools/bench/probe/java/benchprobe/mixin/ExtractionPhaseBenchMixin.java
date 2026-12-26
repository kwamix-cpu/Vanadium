package benchprobe.mixin;

import benchprobe.BenchProbeClient;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public final class ExtractionPhaseBenchMixin {
	@Inject(method = "extract", at = @At("HEAD"), require = 0)
	private void vanadiumBench$extract(CallbackInfo ci) {
		BenchProbeClient.markFramePhase(7);
	}

	@Inject(method = "extract", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extract(Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/Camera;F)V"), require = 0)
	private void vanadiumBench$level(CallbackInfo ci) {
		BenchProbeClient.markFramePhase(8);
	}

	@Inject(method = "extract", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
		target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extract(Lnet/minecraft/client/DeltaTracker;Lnet/minecraft/client/Camera;F)V"), require = 0)
	private void vanadiumBench$levelEnd(CallbackInfo ci) {
		BenchProbeClient.markFramePhase(9);
	}

	@Inject(method = "extract", at = @At("RETURN"), require = 0)
	private void vanadiumBench$extractEnd(CallbackInfo ci) {
		BenchProbeClient.markFramePhase(10);
	}
}
