package com.vanadium;

import com.vanadium.api.VanadiumApi;
import com.vanadium.api.VanadiumCapabilities;
import com.vanadium.api.VanadiumSettingsBridge;
import com.vanadium.api.VanadiumShaderHooks;
import com.vanadium.api.VanadiumVisibilityProvider;
import com.vanadium.core.config.VanadiumConfig;
import com.vanadium.core.diagnostics.MixinHealth;
import com.vanadium.platform.Win32DisplayRuntime;
import com.vanadium.render.culling.VanadiumVisibilityService;
import com.vanadium.render.gui.GuiFeatures;
import com.vanadium.render.pacing.CaptureOptimizationService;
import com.vanadium.visuals.HeldWorldLightTracker;
import com.vanadium.visuals.IrisCompatService;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.color.ColorLerper;
import net.minecraft.client.resources.sounds.BeeAggressiveSoundInstance;
import net.minecraft.client.resources.sounds.BeeFlyingSoundInstance;
import net.minecraft.client.resources.sounds.MinecartSoundInstance;
import java.lang.invoke.MethodHandles;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class VanadiumClient implements ClientModInitializer {
	public static final Logger LOGGER = LoggerFactory.getLogger("VanadiumClient");

	public record ShaderHookSnapshot(VanadiumShaderHooks hooks, long generation) {}

	private static volatile VanadiumVisibilityProvider visibilityProvider = NoopVisibilityProvider.INSTANCE;
	private static final AtomicReference<ShaderHookSnapshot> SHADER_HOOKS =
		new AtomicReference<>(new ShaderHookSnapshot(DefaultShaderHooks.INSTANCE, 0L));
	private static volatile VanadiumApi.Service ownApiService;
	private static volatile String activeBackend = "UNKNOWN";

	@Override
	public void onInitializeClient() {
		VanadiumConfig cfg = VanadiumCommon.config();
		String version = FabricLoader.getInstance()
			.getModContainer(VanadiumCommon.MOD_ID)
			.map(c -> c.getMetadata().getVersion().getFriendlyString())
			.orElse("1.0.0");

		VanadiumSettingsBridge settingsBridge = VanadiumClientBridge.register(version, VanadiumClient::resolveBackend);

		VanadiumApi.Service service = new VanadiumApi.Service() {
			@Override
			public String version() {
				return version;
			}

			@Override
			public VanadiumCapabilities capabilities() {
				return new VanadiumCapabilities(
					cfg.terrainEngineEnabled,
					cfg.entityOcclusionCulling,
					cfg.blockEntityOcclusionCulling,
					cfg.guiLayerIndexing || cfg.guiAnimatedItemBaking,
					cfg.guiFastLtrText || cfg.guiMergeTextDecorations,
					cfg.particleCulling,
					cfg.backendGlDispatchCache || cfg.backendVulkanDispatchCache,
					cfg.engineFastLighting,
					cfg.visualSmoothFog && !SHADER_HOOKS.get().hooks().isExternalShaderPackActive(),
					cfg.visualGradientDithering && !SHADER_HOOKS.get().hooks().isExternalShaderPackActive(),
					cfg.visualDynamicLights && !SHADER_HOOKS.get().hooks().isExternalShaderPackActive(),
					resolveBackend()
				);
			}

			@Override
			public VanadiumVisibilityProvider visibility() {
				return visibilityProvider;
			}

			@Override
			public VanadiumShaderHooks shaders() {
				return SHADER_HOOKS.get().hooks();
			}

			@Override
			public VanadiumSettingsBridge settings() {
				return settingsBridge;
			}
		};
		ownApiService = service;
		VanadiumApi.register(service);

		IrisCompatService.init();
		VanadiumVisibilityService.init();
		GuiFeatures.init();
		Win32DisplayRuntime.init();
		CaptureOptimizationService.init();
		prepareEntityRendering(cfg);

		if (cfg.engineWorkerPriorityIsolation) {
			try {
				Thread.currentThread().setPriority(Math.min(Thread.MAX_PRIORITY, Thread.NORM_PRIORITY + 1));
			} catch (SecurityException ignored) {
			}
		}

		LOGGER.info("Vanadium {} initialized ({})", version, MixinHealth.summary());
	}

	// Link the dye palette and optional light probe while loading. Their first use
	// otherwise builds lambdas during a visible frame as entities enter view.
	private static void prepareEntityRendering(VanadiumConfig cfg) {
		var lookup = MethodHandles.lookup();
		try {
			lookup.ensureInitialized(ColorLerper.Type.class);
			if (cfg.visualHeldWorldLight) lookup.ensureInitialized(HeldWorldLightTracker.class);
			// ClientPacketListener constructs these on the render thread as entities arrive.
			lookup.ensureInitialized(MinecartSoundInstance.class);
			lookup.ensureInitialized(BeeFlyingSoundInstance.class);
			lookup.ensureInitialized(BeeAggressiveSoundInstance.class);
		} catch (IllegalAccessException unavailable) {
			LOGGER.debug("Deferring entity initialization to first use", unavailable);
		}
	}

	private static String resolveBackend() {
		String cur = activeBackend;
		if (!"UNKNOWN".equals(cur)) {
			return cur;
		}
		try {
			var dev = RenderSystem.tryGetDevice();
			if (dev != null) {
				String info = String.valueOf(dev.getDeviceInfo());
				String detected = info.toUpperCase().contains("VULKAN") ? "VULKAN" : "OPENGL";
				activeBackend = detected;
				return detected;
			}
		} catch (Throwable ignored) {}
		return cur;
	}

	public static void setVisibilityProvider(VanadiumVisibilityProvider provider) {
		visibilityProvider = provider != null ? provider : NoopVisibilityProvider.INSTANCE;
	}

	public static void setShaderHooks(VanadiumShaderHooks hooks) {
		VanadiumShaderHooks resolved = hooks != null ? hooks : DefaultShaderHooks.INSTANCE;
		SHADER_HOOKS.updateAndGet(prev -> new ShaderHookSnapshot(resolved, prev.generation() + 1L));
	}

	public static ShaderHookSnapshot currentShaderHookSnapshot() {
		return SHADER_HOOKS.get();
	}

	/**
	 * Live, allocation-free shader-pack active check using atomic API and shader-hook snapshots.
	 * Resolves the active {@link VanadiumShaderHooks} first so even a custom service delegating
	 * to {@link IrisCompatService#INSTANCE} queries Iris live rather than the 250 ms poll cache.
	 */
	public static boolean isExternalShaderPackActiveLive(VanadiumApi.Registration apiReg, ShaderHookSnapshot hookSnap) {
		VanadiumApi.Service svc = apiReg != null ? apiReg.service() : null;
		VanadiumShaderHooks hooks = (svc != null && svc != ownApiService)
			? svc.shaders()
			: (hookSnap != null ? hookSnap.hooks() : DefaultShaderHooks.INSTANCE);
		if (hooks == null || hooks == DefaultShaderHooks.INSTANCE) {
			return false;
		}
		if (hooks == IrisCompatService.INSTANCE) {
			return IrisCompatService.INSTANCE.isExternalShaderPackActiveLive();
		}
		return hooks.isExternalShaderPackActive();
	}

	public static boolean isExternalShaderPackActiveLive() {
		return isExternalShaderPackActiveLive(VanadiumApi.currentRegistration(), SHADER_HOOKS.get());
	}

	public static void setActiveBackend(String backend) {
		activeBackend = backend != null ? backend : "UNKNOWN";
	}

	private enum NoopVisibilityProvider implements VanadiumVisibilityProvider {
		INSTANCE;

		@Override public boolean isSectionVisible(int sectionX, int sectionY, int sectionZ) { return true; }
		@Override public boolean isBoxOccluded(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) { return false; }
		@Override public long terrainRevisionStamp() { return 0L; }
		@Override public int visibleSectionCount() { return 0; }
		@Override public int occludedEntityCount() { return 0; }
		@Override public int occludedBlockEntityCount() { return 0; }
	}

	private enum DefaultShaderHooks implements VanadiumShaderHooks {
		INSTANCE;

		@Override public boolean isExternalShaderPackActive() { return false; }
		@Override public boolean ownsSmoothFog() { return VanadiumCommon.config().visualSmoothFog; }
		@Override public boolean ownsGradientDithering() { return VanadiumCommon.config().visualGradientDithering; }
		@Override public boolean ownsDynamicLighting() { return VanadiumCommon.config().visualDynamicLights; }
	}
}
