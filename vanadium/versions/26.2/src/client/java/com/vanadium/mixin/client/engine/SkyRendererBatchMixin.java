package com.vanadium.mixin.client.engine;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.vanadium.render.engine.LateSky;
import com.vanadium.render.terrain.vulkan.ProjectionCapture;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import com.vanadium.VanadiumCommon;
import com.vanadium.mixin.ClientMixinIntrospection;
import com.vanadium.visuals.VisualsRuntime;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Supplier;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.level.dimension.DimensionType;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the Overworld sky after the solid world, see {@link LateSky}, and leaves out a sun or moon that
 * is off screen. Merges the draws (top disc, sunrise/sunset fan, sun, moon, stars, and dark disc)
 * into a single {@link RenderPass} with pre-uploaded dynamic transforms and zero per-frame matrix
 * or {@code PoseStack} allocations.
 *
 * <p>Eliminates 2-4 redundant render-pass open/close cycles, FBO rebinds, and state invalidations
 * per frame on both OpenGL and Vulkan while preserving exact vanilla draw order, pipelines, and
 * matrix math. Stands down for the End sky, external shader packs, or when another mod mixes into
 * {@link SkyRenderer}.
 */
@Mixin(LevelRenderer.class)
abstract class SkyRendererBatchMixin {
	@Shadow private SkyRenderer skyRenderer;

	@Unique private static final Supplier<String> VANADIUM$SKY_LABEL = () -> "Sky";
	@Unique private static final float VANADIUM$HALF_PI = (float) (Math.PI * 0.5);
	@Unique private static final float VANADIUM$PI = (float) Math.PI;
	@Unique private static final float VANADIUM$NEG_HALF_PI = -VANADIUM$HALF_PI;
	@Unique private static final Vector4f VANADIUM$BLACK_COLOR = new Vector4f(0.0f, 0.0f, 0.0f, 1.0f);

	@Unique private static int vanadium$skyRendererClean = -1;
	// Distinct reusable scratch objects per draw so vanilla DynamicUniformStorage.lastUniform
	// reference retention stays safe even when CountedUniformStorageMixin is disabled.
	@Unique private final Matrix4f vanadium$topMat = new Matrix4f();
	@Unique private final Matrix4f vanadium$sunriseMat = new Matrix4f();
	@Unique private final Matrix4f vanadium$sunMat = new Matrix4f();
	@Unique private final Matrix4f vanadium$moonMat = new Matrix4f();
	@Unique private final Matrix4f vanadium$starsMat = new Matrix4f();
	@Unique private final Matrix4f vanadium$darkMat = new Matrix4f();
	@Unique private final Vector4f vanadium$topColor = new Vector4f();
	@Unique private final Vector4f vanadium$sunriseColor = new Vector4f();
	@Unique private final Vector4f vanadium$celestialColor = new Vector4f();
	@Unique private final Vector4f vanadium$starsColor = new Vector4f();

	@Unique
	private static boolean vanadium$canBatchSky() {
		int clean = vanadium$skyRendererClean;
		if (clean < 0) {
			clean = ClientMixinIntrospection.hasForeignMixins(SkyRenderer.class) ? 0 : 1;
			vanadium$skyRendererClean = clean;
		}
		return clean == 1
			&& (VanadiumCommon.config().backendGlDispatchCache || VanadiumCommon.config().backendVulkanDispatchCache)
			&& !VisualsRuntime.externalShadersActive();
	}

	@Unique
	private static Vector4f vanadium$fillArgb(Vector4f dst, int argb) {
		return dst.set(
			((argb >>> 16) & 0xFF) * (1.0f / 255.0f),
			((argb >>> 8) & 0xFF) * (1.0f / 255.0f),
			(argb & 0xFF) * (1.0f / 255.0f),
			((argb >>> 24) & 0xFF) * (1.0f / 255.0f)
		);
	}

	@Inject(method = "lambda$addSkyPass$0", at = @At("HEAD"), cancellable = true)
	private void vanadium$batchOverworldSkyPass(GpuBufferSlice fog, SkyRenderState state, CallbackInfo ci) {
		if (state.skybox == DimensionType.Skybox.END
			|| this.skyRenderer == null
			|| !(this.skyRenderer instanceof SkyRendererAccessor sky)
			|| sky.vanadium$renderTarget().getColorTextureView() == null
			|| !vanadium$canBatchSky()) {
			return;
		}
		ci.cancel();
		Matrix4fc projection = ProjectionCapture.lookup(RenderSystem.getProjectionMatrixBuffer());
		if (LateSky.enabled && projection != null) {
			LateSky.hold(state, projection);
			return;
		}
		RenderSystem.setShaderFog(fog);
		vanadium$drawSky(sky, state, projection, false);
	}

	@Inject(method = "lambda$addMainPass$0", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
		target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;executeSolid()V"))
	private void vanadium$lateSky(CallbackInfo ci) {
		SkyRenderState state = LateSky.take();
		if (state == null || !(this.skyRenderer instanceof SkyRendererAccessor sky)) {
			return;
		}
		GpuBufferSlice before = RenderSystem.getProjectionMatrixBuffer();
		ProjectionType type = RenderSystem.getProjectionType();
		LateSky.useFarProjection();
		vanadium$drawSky(sky, state, ProjectionCapture.lookup(before), true);
		RenderSystem.setProjectionMatrix(before, type);
	}

	@Unique
	private static RenderPipeline vanadium$sky(RenderPipeline pipeline, boolean late) {
		return late ? LateSky.behind(pipeline) : pipeline;
	}

	@Unique
	private void vanadium$drawSky(SkyRendererAccessor sky, SkyRenderState state, @Nullable Matrix4fc projection, boolean late) {

		RenderTarget rt = sky.vanadium$renderTarget();
		GpuTextureView colorView = rt.getColorTextureView();
		GpuTextureView depthView = rt.getDepthTextureView();

		DynamicUniforms dyn = RenderSystem.getDynamicUniforms();
		Matrix4fStack mv = RenderSystem.getModelViewStack();

		// 1. Top sky disc transform
		this.vanadium$topMat.set(mv);
		GpuBufferSlice topDiscUbo = dyn.writeTransform(this.vanadium$topMat, vanadium$fillArgb(this.vanadium$topColor, state.skyColor));

		// 2. Sunrise/sunset transform (only when visible)
		float sunriseAlpha = ARGB.alphaFloat(state.sunriseAndSunsetColor);
		GpuBufferSlice sunriseUbo = null;
		if (sunriseAlpha > 0.001f) {
			float zDeg = Mth.sin(state.sunAngle) < 0.0f ? (VANADIUM$PI + VANADIUM$HALF_PI) : VANADIUM$HALF_PI;
			this.vanadium$sunriseMat.set(mv).rotateX(VANADIUM$HALF_PI).rotateZ(zDeg).scale(1.0f, 1.0f, sunriseAlpha);
			sunriseUbo = dyn.writeTransform(this.vanadium$sunriseMat, vanadium$fillArgb(this.vanadium$sunriseColor, state.sunriseAndSunsetColor));
		}

		// 3. Sun transform
		float rain = state.rainBrightness;
		this.vanadium$celestialColor.set(1.0f, 1.0f, 1.0f, rain);
		this.vanadium$sunMat.set(mv).rotateY(VANADIUM$NEG_HALF_PI).rotateX(state.sunAngle).translate(0.0f, 100.0f, 0.0f).scale(30.0f, 1.0f, 30.0f);
		// One of the two is nearly always behind the horizon or the player.
		GpuBufferSlice sunUbo = projection != null && LateSky.offScreen(projection, this.vanadium$sunMat) ? null
			: dyn.writeTransform(this.vanadium$sunMat, this.vanadium$celestialColor);

		// 4. Moon transform
		this.vanadium$moonMat.set(mv).rotateY(VANADIUM$NEG_HALF_PI).rotateX(state.moonAngle).translate(0.0f, 100.0f, 0.0f).scale(20.0f, 1.0f, 20.0f);
		GpuBufferSlice moonUbo = projection != null && LateSky.offScreen(projection, this.vanadium$moonMat) ? null
			: dyn.writeTransform(this.vanadium$moonMat, this.vanadium$celestialColor);

		// 5. Stars transform (only when visible)
		boolean drawStars = state.starBrightness > 0.0f;
		GpuBufferSlice starsUbo = null;
		int starIndexCount = 0;
		if (drawStars) {
			starIndexCount = sky.vanadium$starIndexCount();
			float sb = state.starBrightness;
			this.vanadium$starsColor.set(sb, sb, sb, sb);
			this.vanadium$starsMat.set(mv).rotateY(VANADIUM$NEG_HALF_PI).rotateX(state.starAngle);
			starsUbo = dyn.writeTransform(this.vanadium$starsMat, this.vanadium$starsColor);
		}

		// 6. Dark disc transform (only when below horizon)
		GpuBufferSlice darkDiscUbo = null;
		if (state.shouldRenderDarkDisc) {
			this.vanadium$darkMat.set(mv).translate(0.0f, 12.0f, 0.0f);
			darkDiscUbo = dyn.writeTransform(this.vanadium$darkMat, VANADIUM$BLACK_COLOR);
		}

		// Ensure the shared sequential quad index buffer is sized BEFORE opening the RenderPass.
		RenderSystem.AutoStorageIndexBuffer quadIndices = sky.vanadium$quadIndices();
		GpuBuffer indexBuf = quadIndices.getBuffer(drawStars ? Math.max(6, starIndexCount) : 6);
		var indexType = quadIndices.type();
		TextureAtlas celestials = sky.vanadium$celestialsAtlas();

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
			VANADIUM$SKY_LABEL, colorView, Optional.empty(), depthView, OptionalDouble.empty()
		)) {
			// Top sky disc
			pass.setPipeline(vanadium$sky(RenderPipelines.SKY, late));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform("DynamicTransforms", topDiscUbo);
			pass.setVertexBuffer(0, sky.vanadium$topSkyBuffer().slice());
			pass.draw(10, 1, 0, 0);

			// Sunrise / sunset fan
			if (sunriseUbo != null) {
				pass.setPipeline(vanadium$sky(RenderPipelines.SUNRISE_SUNSET, late));
				pass.setUniform("DynamicTransforms", sunriseUbo);
				pass.setVertexBuffer(0, sky.vanadium$sunriseBuffer().slice());
				pass.draw(18, 1, 0, 0);
			}

			// Sun + Moon share CELESTIAL pipeline, Sampler0 (celestialsAtlas), and index buffer!
			if (sunUbo != null || moonUbo != null) {
				pass.setPipeline(vanadium$sky(RenderPipelines.CELESTIAL, late));
				pass.bindTexture("Sampler0", celestials.getTextureView(), celestials.getSampler());
				pass.setIndexBuffer(indexBuf, indexType);
			}
			if (sunUbo != null) {
				pass.setUniform("DynamicTransforms", sunUbo);
				pass.setVertexBuffer(0, sky.vanadium$sunBuffer().slice());
				pass.drawIndexed(6, 1, 0, 0, 0);
			}
			if (moonUbo != null) {
				pass.setUniform("DynamicTransforms", moonUbo);
				pass.setVertexBuffer(0, sky.vanadium$moonBuffer().slice());
				pass.drawIndexed(6, 1, 0, state.moonPhase.index() * 4, 0);
			}

			// Stars
			if (drawStars) {
				pass.setPipeline(vanadium$sky(RenderPipelines.STARS, late));
				pass.setIndexBuffer(indexBuf, indexType);
				pass.setUniform("DynamicTransforms", starsUbo);
				pass.setVertexBuffer(0, sky.vanadium$starBuffer().slice());
				pass.drawIndexed(starIndexCount, 1, 0, 0, 0);
			}

			// Bottom dark disc
			if (darkDiscUbo != null) {
				pass.setPipeline(vanadium$sky(RenderPipelines.SKY, late));
				pass.setUniform("DynamicTransforms", darkDiscUbo);
				pass.setVertexBuffer(0, sky.vanadium$bottomSkyBuffer().slice());
				pass.draw(10, 1, 0, 0);
			}
		}
	}
}
