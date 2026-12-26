package com.gauntlet.mixin.client.fastwrite;

import com.gauntlet.mixin.ClientMixinIntrospection;
import com.gauntlet.render.fastwrite.FastCuboidWriter;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Establishes a reentrant, exception-safe render-thread validation scope around
 * {@link Model#renderToBuffer} inside {@link ModelFeatureRenderer#prepareModel} for pure vanilla
 * {@code net.minecraft.client.model.*} models so {@link FastCuboidWriter} validates each shared
 * {@code ModelPart.Cube} once per frame rather than repeating 54-field mutation checks across every
 * mob/chest instance of the same model.
 */
@Mixin(ModelFeatureRenderer.class)
abstract class ModelFeatureRendererScopeMixin {
	@Unique private static volatile int gauntlet$baseModelClean = -1;
	@Unique private static Class<?> gauntlet$lastModelCls0;
	@Unique private static Class<?> gauntlet$lastModelCls1;
	@Unique private static boolean gauntlet$lastModelVanilla0;
	@Unique private static boolean gauntlet$lastModelVanilla1;
	@Unique
	private static final ClassValue<Boolean> GAUNTLET$VANILLA_MODEL = new ClassValue<>() {
		@Override
		protected Boolean computeValue(Class<?> type) {
			if (!type.getName().startsWith("net.minecraft.client.model.")) {
				return false;
			}
			for (Class<?> c = type; c != null && c != Model.class; c = c.getSuperclass()) {
				if (ClientMixinIntrospection.hasForeignModelGeometryHooks(c)) {
					return false;
				}
			}
			return true;
		}
	};

	@Unique
	private static boolean gauntlet$isVanillaModelRenderThread(Model<?> model) {
		int base = gauntlet$baseModelClean;
		if (base < 0) {
			boolean clean = !ClientMixinIntrospection.hasForeignMethodHooks(Model.class)
				&& !ClientMixinIntrospection.hasForeignMethodHooks(ModelPart.class)
				&& !ClientMixinIntrospection.hasForeignMethodHooks(ModelPart.Cube.class);
			base = clean ? 1 : 0;
			gauntlet$baseModelClean = base;
		}
		if (base == 0 || model == null) {
			return false;
		}
		Class<?> cls = model.getClass();
		if (cls == gauntlet$lastModelCls0) {
			return gauntlet$lastModelVanilla0;
		}
		if (cls == gauntlet$lastModelCls1) {
			return gauntlet$lastModelVanilla1;
		}
		boolean ok = GAUNTLET$VANILLA_MODEL.get(cls);
		gauntlet$lastModelCls1 = gauntlet$lastModelCls0;
		gauntlet$lastModelVanilla1 = gauntlet$lastModelVanilla0;
		gauntlet$lastModelCls0 = cls;
		gauntlet$lastModelVanilla0 = ok;
		return ok;
	}

	@Redirect(
		method = "prepareModel",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/model/Model;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;III)V"
		)
	)
	private void gauntlet$scopeVanillaModelValidation(
		Model<?> model,
		PoseStack poseStack,
		VertexConsumer consumer,
		int packedLight,
		int packedOverlay,
		int color
	) {
		if (!FastCuboidWriter.isOnRenderThread()) {
			model.renderToBuffer(poseStack, consumer, packedLight, packedOverlay, color);
			return;
		}
		long prev = gauntlet$isVanillaModelRenderThread(model)
			? FastCuboidWriter.enterVanillaModelScope()
			: FastCuboidWriter.clearVanillaModelScope();
		try {
			model.renderToBuffer(poseStack, consumer, packedLight, packedOverlay, color);
		} finally {
			FastCuboidWriter.exitVanillaModelScope(prev);
		}
	}
}
