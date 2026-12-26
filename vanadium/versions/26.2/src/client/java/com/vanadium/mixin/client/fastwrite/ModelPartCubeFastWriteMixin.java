package com.vanadium.mixin.client.fastwrite;

import com.vanadium.render.fastwrite.CompiledCubeAccess;
import com.vanadium.render.fastwrite.CompiledCuboid;
import com.vanadium.render.fastwrite.FastCuboidWriter;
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
	@Unique private boolean vanadium$mirrored;
	@Unique private CompiledCuboid vanadium$compiled;

	@Override
	public CompiledCuboid vanadium$compiledCuboid() {
		return vanadium$compiled;
	}

	@Override
	public ModelPart.Polygon[] vanadium$polygons() {
		return polygons;
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$rememberMirror(CallbackInfo ci, @Local(argsOnly = true) boolean mirror) {
		vanadium$mirrored = mirror;
		vanadium$compiled = CompiledCuboid.compile(polygons);
	}

	@Inject(method = "compile", at = @At("HEAD"), cancellable = true)
	private void vanadium$writeCube(PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay, int color,
			CallbackInfo ci) {
		CompiledCuboid compiled = vanadium$compiled;
		if (compiled != null && FastCuboidWriter.writeCompiled(consumer, pose, compiled, polygons, light, overlay, color)) {
			ci.cancel();
			return;
		}
		if (FastCuboidWriter.write(consumer, pose, polygons, light, overlay, color, vanadium$mirrored)) {
			ci.cancel();
		}
	}
}
