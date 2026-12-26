package benchprobe.mixin;

import benchprobe.GpuPassTimer;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderPassDescriptor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CommandEncoder.class)
abstract class GpuPassBenchMixin {
	@Unique private String vanadiumBench$pass = "?";

	@Inject(method = "createRenderPass(Lcom/mojang/blaze3d/systems/RenderPassDescriptor;)Lcom/mojang/blaze3d/systems/RenderPass;", at = @At("HEAD"))
	private void vanadiumBench$before(RenderPassDescriptor descriptor, CallbackInfoReturnable<RenderPass> cir) {
		if (!GpuPassTimer.ENABLED) return;
		vanadiumBench$pass = descriptor.label().get();
		GpuPassTimer.stamp((CommandEncoder) (Object) this, "(between passes)");
	}

	@Inject(method = "submitRenderPass", at = @At("TAIL"))
	private void vanadiumBench$after(CallbackInfo ci) {
		if (GpuPassTimer.ENABLED) GpuPassTimer.stamp((CommandEncoder) (Object) this, vanadiumBench$pass);
	}
}
