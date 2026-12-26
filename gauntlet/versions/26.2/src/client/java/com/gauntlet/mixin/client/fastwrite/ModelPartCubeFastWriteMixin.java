package com.gauntlet.mixin.client.fastwrite;

import com.gauntlet.render.fastwrite.CompiledCubeAccess;
import com.gauntlet.render.fastwrite.CompiledCuboid;
import com.gauntlet.render.fastwrite.FastCuboidWriter;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelPart.Cube.class)
abstract class ModelPartCubeFastWriteMixin implements CompiledCubeAccess {
	@Shadow @Final public ModelPart.Polygon[] polygons;
	@Unique private boolean gauntlet$mirrored;
	@Unique private CompiledCuboid gauntlet$compiled;

	@Override
	public CompiledCuboid gauntlet$compiledCuboid() {
		return gauntlet$compiled;
	}

	@Override
	public ModelPart.Polygon[] gauntlet$polygons() {
		return polygons;
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void gauntlet$rememberMirror(CallbackInfo ci, @Local(argsOnly = true) boolean mirror) {
		gauntlet$mirrored = mirror;
		gauntlet$compiled = CompiledCuboid.compile(polygons);
	}

	@Inject(method = "compile", at = @At("HEAD"), cancellable = true)
	private void gauntlet$writeCube(PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay, int color,
			CallbackInfo ci) {
		CompiledCuboid compiled = gauntlet$compiled;
		if (compiled != null && FastCuboidWriter.writeCompiled(consumer, pose, compiled, polygons, light, overlay, color)) {
			ci.cancel();
			return;
		}
		if (FastCuboidWriter.write(consumer, pose, polygons, light, overlay, color, gauntlet$mirrored)) {
			ci.cancel();
		}
	}
}
