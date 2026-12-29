package com.vanadium;

import com.vanadium.api.VanadiumApi;
import com.vanadium.api.VanadiumCapabilities;
import com.vanadium.api.VanadiumShaderHooks;
import com.vanadium.api.VanadiumVisibilityProvider;
import com.vanadium.core.diagnostics.MixinHealth;
import com.vanadium.platform.Win32DisplayRuntime;
import com.vanadium.render.culling.VanadiumVisibilityService;
import com.vanadium.render.gui.GuiFeatures;
import com.vanadium.render.pacing.CaptureOptimizationService;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.vulkan.Vulkan;
import com.vanadium.visuals.IrisCompatService;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;

/** For the versions without a Vulkan renderer of their own. This client keeps vanilla world rendering and shader ownership. */
public final class VanadiumClient implements ClientModInitializer, VanadiumApi.Service, VanadiumShaderHooks {
	public static final Logger LOGGER = VanadiumCommon.LOGGER;
	static final String SHARE_FRAME_PACER = "vanadium:frame_pacer";
	private static volatile VanadiumShaderHooks shaderHooks = IrisCompatService.INSTANCE;

	public static void setShaderHooks(VanadiumShaderHooks hooks) {
		shaderHooks = hooks != null ? hooks : IrisCompatService.INSTANCE;
	}

	private static VanadiumVisibilityProvider visibility;

	public static void setVisibilityProvider(VanadiumVisibilityProvider provider) {
		visibility = provider;
	}

	private final String version = FabricLoader.getInstance().getModContainer(VanadiumCommon.MOD_ID)
		.orElseThrow().getMetadata().getVersion().getFriendlyString();

	@Override
	public void onInitializeClient() {
		VanadiumVisibilityService.init();
		VanadiumApi.register(this);
		GuiFeatures.init();
		Win32DisplayRuntime.init();
		CaptureOptimizationService.init();
		FabricLoader.getInstance().getObjectShare().put(SHARE_FRAME_PACER, buildInputSamplingBridge());
		LOGGER.info("Vanadium {} initialized ({})", version, MixinHealth.summary());
	}

	/** Publishes input-sampling ownership and consumption handshake only, leaving legacy pacing ownership unchanged. */
	static Map<String, Object> buildInputSamplingBridge() {
		return Map.of(
			"ownsInputSampling", (BooleanSupplier) VanadiumPacerRuntime::ownsInputSampling,
			"onExternalInputConsumed", (Runnable) VanadiumPacerRuntime::onExternalInputConsumed
		);
	}

	@Override public String version() { return version; }

	@Override
	public VanadiumCapabilities capabilities() {
		var cfg = VanadiumCommon.config();
		return new VanadiumCapabilities(
			cfg.terrainEngineEnabled && MixinHealth.isApplied("ArenaDrawMixin"),
			cfg.entityOcclusionCulling && MixinHealth.isApplied("EntityOcclusionMixin"),
			cfg.blockEntityOcclusionCulling && MixinHealth.isApplied("BlockEntityOcclusionMixin"),
			MixinHealth.isApplied("ScreenRectangleFastMixin"),
			false,
			cfg.particleCulling && MixinHealth.isApplied("QuadParticleCullingMixin"),
			false, MixinHealth.isApplied("LightWorkMixin"),
			false, false, false, Vulkan.active() ? "VULKAN" : "OPENGL");
	}

	@Override public VanadiumVisibilityProvider visibility() { return visibility; }

	@Override public VanadiumShaderHooks shaders() { return this; }
	@Override public boolean isExternalShaderPackActive() {
		VanadiumShaderHooks current = shaderHooks;
		return current instanceof IrisCompatService iris
			? iris.isExternalShaderPackActiveLive() : current.isExternalShaderPackActive();
	}
	@Override public boolean ownsSmoothFog() { return false; }
	@Override public boolean ownsGradientDithering() { return false; }
	@Override public boolean ownsDynamicLighting() { return false; }
}
