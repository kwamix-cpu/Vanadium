package com.gauntlet;

import com.gauntlet.api.GauntletApi;
import com.gauntlet.api.GauntletCapabilities;
import com.gauntlet.api.GauntletSettingsBridge;
import com.gauntlet.api.GauntletShaderHooks;
import com.gauntlet.api.GauntletVisibilityProvider;
import com.gauntlet.core.config.GauntletConfig;
import com.gauntlet.core.diagnostics.MixinHealth;
import com.gauntlet.platform.Win32DisplayRuntime;
import com.gauntlet.render.culling.GauntletVisibilityService;
import com.gauntlet.render.gui.GuiFeatures;
import com.gauntlet.render.pacing.CaptureOptimizationService;
import com.gauntlet.visuals.HeldWorldLightTracker;
import com.gauntlet.visuals.IrisCompatService;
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

public final class GauntletClient implements ClientModInitializer {
	public static final Logger LOGGER = LoggerFactory.getLogger("GauntletClient");

	public record ShaderHookSnapshot(GauntletShaderHooks hooks, long generation) {}

	private static volatile GauntletVisibilityProvider visibilityProvider = NoopVisibilityProvider.INSTANCE;
	private static final AtomicReference<ShaderHookSnapshot> SHADER_HOOKS =
		new AtomicReference<>(new ShaderHookSnapshot(DefaultShaderHooks.INSTANCE, 0L));
	private static volatile GauntletApi.Service ownApiService;
	private static volatile String activeBackend = "UNKNOWN";

	@Override
	public void onInitializeClient() {
		GauntletConfig cfg = GauntletCommon.config();
		String version = FabricLoader.getInstance()
			.getModContainer(GauntletCommon.MOD_ID)
			.map(c -> c.getMetadata().getVersion().getFriendlyString())
			.orElse("1.0.0");

		GauntletSettingsBridge settingsBridge = GauntletClientBridge.register(version, GauntletClient::resolveBackend);

		GauntletApi.Service service = new GauntletApi.Service() {
			@Override
			public String version() {
				return version;
			}

			@Override
			public GauntletCapabilities capabilities() {
				return new GauntletCapabilities(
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
			public GauntletVisibilityProvider visibility() {
				return visibilityProvider;
			}

			@Override
			public GauntletShaderHooks shaders() {
				return SHADER_HOOKS.get().hooks();
			}

			@Override
			public GauntletSettingsBridge settings() {
				return settingsBridge;
			}
		};
		ownApiService = service;
		GauntletApi.register(service);

		IrisCompatService.init();
		GauntletVisibilityService.init();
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

		LOGGER.info("Gauntlet {} initialized ({})", version, MixinHealth.summary());
	}

	// Link the dye palette and optional light probe while loading. Their first use
	// otherwise builds lambdas during a visible frame as entities enter view.
	private static void prepareEntityRendering(GauntletConfig cfg) {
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

	public static void setVisibilityProvider(GauntletVisibilityProvider provider) {
		visibilityProvider = provider != null ? provider : NoopVisibilityProvider.INSTANCE;
	}

	public static void setShaderHooks(GauntletShaderHooks hooks) {
		GauntletShaderHooks resolved = hooks != null ? hooks : DefaultShaderHooks.INSTANCE;
		SHADER_HOOKS.updateAndGet(prev -> new ShaderHookSnapshot(resolved, prev.generation() + 1L));
	}

	public static ShaderHookSnapshot currentShaderHookSnapshot() {
		return SHADER_HOOKS.get();
	}

	/**
	 * Live, allocation-free shader-pack active check using atomic API and shader-hook snapshots.
	 * Resolves the active {@link GauntletShaderHooks} first so even a custom service delegating
	 * to {@link IrisCompatService#INSTANCE} queries Iris live rather than the 250 ms poll cache.
	 */
	public static boolean isExternalShaderPackActiveLive(GauntletApi.Registration apiReg, ShaderHookSnapshot hookSnap) {
		GauntletApi.Service svc = apiReg != null ? apiReg.service() : null;
		GauntletShaderHooks hooks = (svc != null && svc != ownApiService)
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
		return isExternalShaderPackActiveLive(GauntletApi.currentRegistration(), SHADER_HOOKS.get());
	}

	public static void setActiveBackend(String backend) {
		activeBackend = backend != null ? backend : "UNKNOWN";
	}

	private enum NoopVisibilityProvider implements GauntletVisibilityProvider {
		INSTANCE;

		@Override public boolean isSectionVisible(int sectionX, int sectionY, int sectionZ) { return true; }
		@Override public boolean isBoxOccluded(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) { return false; }
		@Override public long terrainRevisionStamp() { return 0L; }
		@Override public int visibleSectionCount() { return 0; }
		@Override public int occludedEntityCount() { return 0; }
		@Override public int occludedBlockEntityCount() { return 0; }
	}

	private enum DefaultShaderHooks implements GauntletShaderHooks {
		INSTANCE;

		@Override public boolean isExternalShaderPackActive() { return false; }
		@Override public boolean ownsSmoothFog() { return GauntletCommon.config().visualSmoothFog; }
		@Override public boolean ownsGradientDithering() { return GauntletCommon.config().visualGradientDithering; }
		@Override public boolean ownsDynamicLighting() { return GauntletCommon.config().visualDynamicLights; }
	}
}
