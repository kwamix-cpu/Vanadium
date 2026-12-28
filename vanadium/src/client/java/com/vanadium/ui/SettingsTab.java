package com.vanadium.ui;

import static com.vanadium.ui.VideoPalette.colors;

import com.vanadium.api.VanadiumApi;
import com.vanadium.api.VanadiumVisibilityProvider;
import com.vanadium.core.config.VanadiumConfig;
import com.vanadium.core.pacing.FrameConductor;
import com.vanadium.core.culling.DrawDistancePolicy;
import com.vanadium.core.diagnostics.MixinHealth;
import com.vanadium.core.diagnostics.StutterRecorder;
import com.vanadium.core.memory.MemoryPressurePolicy;
import com.vanadium.core.visuals.StandDownPolicy;
import com.vanadium.platform.RenderPlatform;
import com.vanadium.platform.Win32BufferedRawMouse;
import com.vanadium.platform.Win32DisplayRuntime;
import com.vanadium.render.backend.VulkanModernCapabilities;
import com.vanadium.render.pacing.CaptureOptimizationService;
import com.vanadium.render.pacing.ConductorRuntime;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.visuals.AnisotropyService;
import com.vanadium.visuals.DynamicLightTracker;
import com.vanadium.visuals.HeldWorldLightTracker;
import com.vanadium.visuals.PerformanceRecorder;
import com.vanadium.visuals.VisualsDiagnostics;
import com.vanadium.visuals.VisualsRuntime;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** The pages of the settings screen, in sidebar order, and the rows each one shows. */
enum SettingsTab {
	GENERAL("general", Group.MINECRAFT),
	QUALITY("quality", Group.MINECRAFT),
	SETUP("setup", Group.VANADIUM),
	PACING("pacing", Group.VANADIUM),
	CULLING("culling", Group.VANADIUM),
	VISUALS("visuals", Group.VANADIUM),
	INTERFACE("interface", Group.VANADIUM),
	RENDERING("rendering", Group.VANADIUM),
	ENGINE("engine", Group.VANADIUM),
	DIAGNOSTICS("diagnostics", Group.VANADIUM);

	enum Group {
		MINECRAFT,
		VANADIUM;

		private final String titleKey;
		private final Component titleComponent;

		Group() {
			this.titleKey = "vanadium.group." + name().toLowerCase(Locale.ROOT);
			this.titleComponent = Component.translatable(this.titleKey);
		}

		String titleKey() {
			return titleKey;
		}

		Component titleComponent() {
			return titleComponent;
		}
	}

	private static final List<Integer> ATLAS_SIZES = List.of(256, 512, 1024, 2048, 4096);
	private static final List<Integer> PARTICLE_CAPS = List.of(512, 1024, 2048, 4096, 8192, 16384, 32768, 65536);
	private static final List<Integer> ANISOTROPY = List.of(0, 2, 4, 8, 16);
	private static final SettingsTab[] ALL_TABS = values();
	private static Language cachedOnOffLang;
	private static String cachedOnText;
	private static String cachedOffText;
	private static final Function<Boolean, String> ON_OFF_FORMAT = v -> {
		Language lang = Language.getInstance();
		if (cachedOnOffLang != lang) {
			cachedOnOffLang = lang;
			cachedOnText = Component.translatable("vanadium.ui.on").getString();
			cachedOffText = Component.translatable("vanadium.ui.off").getString();
		}
		return Boolean.TRUE.equals(v) ? cachedOnText : cachedOffText;
	};

	final String id;
	final Group group;
	private final String titleKey;
	private final String shortKey;
	private final String subtitleKey;
	private final Component titleComponent;
	private final Component shortComponent;
	private final Component subtitleComponent;

	SettingsTab(String id, Group group) {
		this.id = id;
		this.group = group;
		this.titleKey = "vanadium.tab." + id;
		this.shortKey = "vanadium.tab." + id + ".short";
		this.subtitleKey = "vanadium.tab." + id + ".subtitle";
		this.titleComponent = Component.translatable(this.titleKey);
		this.shortComponent = Component.translatable(this.shortKey);
		this.subtitleComponent = Component.translatable(this.subtitleKey);
	}

	String titleKey() {
		return titleKey;
	}

	String shortKey() {
		return shortKey;
	}

	String subtitleKey() {
		return subtitleKey;
	}

	Component titleComponent() {
		return titleComponent;
	}

	Component shortComponent() {
		return shortComponent;
	}

	Component subtitleComponent() {
		return subtitleComponent;
	}

	List<SettingRow> rows(VanadiumConfig c, VanillaVideoOptions vanilla) {
		List<SettingRow> r = new ArrayList<>(24);
		switch (this) {
			case GENERAL -> vanilla.general(r);
			case QUALITY -> quality(r, c, vanilla);
			case SETUP -> SetupTool.add(r, c, () -> {
				List<SettingRow> options = new ArrayList<>();
				for (SettingsTab page : ALL_TABS) {
					if (page != SETUP && page != DIAGNOSTICS) options.addAll(page.rows(c, vanilla));
				}
				return options;
			});
			case PACING -> pacing(r, c, vanilla);
			case RENDERING -> rendering(r, c, vanilla);
			case CULLING -> culling(r, c);
			case VISUALS -> visuals(r, c, vanilla);
			case INTERFACE -> gui(r, c, vanilla);
			case ENGINE -> engine(r, c);
			case DIAGNOSTICS -> diagnostics(r, c, vanilla);
		}
		return r;
	}

	private static void quality(List<SettingRow> r, VanadiumConfig c, VanillaVideoOptions vanilla) {
		vanilla.quality(r);
		toggles(r, c, "visualCrispMipmaps");
		r.add(choice(c, "visualAnisotropicLevel", ANISOTROPY, v -> v == 0 ? text("vanadium.ui.off") : v + "x")
			.dependsOn("visualCrispMipmaps", () -> c.visualCrispMipmaps));
		r.add(new SettingRow.Stat("vanadium.stat.terrainFilter", () -> terrainFilter(vanilla), () -> colors.ink)
			.hintWhen(() -> Component.translatable(terrainFilterHint(vanilla))));
	}

	private static String terrainFilter(VanillaVideoOptions vanilla) {
		if (VisualsRuntime.externalShadersActive()) {
			return text("vanadium.filter.shaderPack");
		}
		TextureFilteringMethod method = vanilla.options.textureFiltering().get();
		if (method == TextureFilteringMethod.RGSS) {
			return text("options.textureFiltering.rgss");
		}
		int level = method == TextureFilteringMethod.ANISOTROPIC ? vanilla.options.maxAnisotropyValue() : 1;
		int effective = AnisotropyService.terrainAnisotropy(level, false);
		return effective > 1 ? text("vanadium.filter.anisotropic", effective) : text("vanadium.filter.standard");
	}

	private static String terrainFilterHint(VanillaVideoOptions vanilla) {
		String reason = terrainFilterOverride(vanilla);
		return reason != null ? reason + ".hint" : "vanadium.stat.terrainFilter.hint";
	}

	static String terrainFilterOverride(VanillaVideoOptions vanilla) {
		if (VisualsRuntime.externalShadersActive()) {
			return "vanadium.filter.shaderPack";
		}
		if (vanilla.options.textureFiltering().get() == TextureFilteringMethod.RGSS) {
			return "vanadium.filter.rgss";
		}
		if (VisualsRuntime.anisotropy() > 1 && AnisotropyService.terrainAnisotropy(1, false) == 1) {
			return "vanadium.filter.unsupported";
		}
		return null;
	}

	/** Everything that decides when a frame reaches the screen: pacer, Vulkan latency, window path, capture. */
	private static void pacing(List<SettingRow> r, VanadiumConfig c, VanillaVideoOptions vanilla) {
		r.add(new SettingRow.Header("vanadium.section.limits"));
		r.add(new SettingRow.Stat("vanadium.stat.limit", () -> {
			int cap = VisualsDiagnostics.targetFps(Minecraft.getInstance());
			String limit = cap > 0 ? text("vanadium.unit.fps", cap) : text("options.framerateLimit.max");
			String owner = switch (VanadiumPacerRuntime.budget().owner()) {
				case AURORA -> "Aurora";
				case VANADIUM -> "Vanadium";
				case VANILLA -> "Minecraft";
			};
			return (vanilla.options.enableVsync().get() ? text("vanadium.status.sync", limit) : limit) + " · " + owner;
		}, () -> colors.ink).hintWhen(() -> Component.literal(VanadiumPacerRuntime.statusLine())));
		r.add(new SettingRow.Action("jumpLimit", host -> host.jump(GENERAL, "extendedFpsLimit")));
		r.add(new SettingRow.Header("vanadium.section.capture"));
		r.add(choice(c, "captureOptimizationMode", List.of(VanadiumConfig.CaptureOptimizationMode.values()),
			m -> text("vanadium.ui." + m.name().toLowerCase(Locale.ROOT))));
		r.add(choice(c, "captureFpsCapMode", List.of(VanadiumConfig.CaptureFpsCapMode.values()), m -> switch (m) {
			case OFF -> text("vanadium.ui.off");
			case REFRESH_RATE -> text("vanadium.capture.refreshRate");
			default -> text("vanadium.unit.fps", m.name().substring("FPS_".length()));
		}).dependsOn(
			() -> !c.framePacerEnabled ? "framePacerEnabled" : "captureOptimizationMode",
			() -> c.framePacerEnabled && c.captureOptimizationMode != VanadiumConfig.CaptureOptimizationMode.OFF));
		r.add(new SettingRow.Header("vanadium.section.background"));
		vanilla.add(r, vanilla.options.inactivityFpsLimit());
		toggles(r, c, "unfocusedFpsLimitEnabled");
		r.add(slider(c, "unfocusedFpsLimit", 5, 240, 5, v -> text("vanadium.unit.fps", v.intValue()))
			.dependsOn("unfocusedFpsLimitEnabled", () -> c.unfocusedFpsLimitEnabled));
		r.add(new SettingRow.Header("vanadium.section.pacing"));
		toggles(r, c, "framePacerEnabled");
		r.add(toggle(c, "framePacerLowLatency").dependsOn("framePacerEnabled", () -> c.framePacerEnabled));
		r.add(toggle(c, "framePacerPreTickInput").dependsOn("framePacerLowLatency",
			() -> c.framePacerEnabled && c.framePacerLowLatency));
		toggles(r, c, "framePacerSubMsTimer");
		r.add(toggle(c, "framePacerAdaptiveUploadBudget").dependsOn("framePacerEnabled", () -> c.framePacerEnabled));
		r.add(slider(c, "framePacerSpinTailMicros", 100, 3000, 50, v -> text("vanadium.unit.microseconds", v.intValue()))
			.dependsOn("framePacerEnabled", () -> c.framePacerEnabled));
		r.add(new SettingRow.Header("vanadium.section.vulkanPresent"));
		r.add(choice(c, "backendVulkanLowLatency", List.of(VanadiumConfig.VulkanLowLatencyMode.values()), m -> switch (m) {
			case OFF -> text("vanadium.latency.off");
			case REFLEX -> text("vanadium.latency.reflex");
			case ULTRA -> text(RenderPlatform.isVulkanNativeLowLatencyActive()
				? "vanadium.latency.ultraBoost" : "vanadium.latency.ultra");
		}));
		r.add(toggle(c, "backendVulkanMailboxUncapped"));
		r.add(tearFreeFallback(c));
		if (VulkanModernCapabilities.presentMode() != VulkanModernCapabilities.PresentMode.UNKNOWN) {
			r.add(new SettingRow.Stat("vanadium.stat.presentMode",
				() -> text(presentModeKey()), () -> colors.ink)
				.hintWhen(() -> Component.translatable(presentModeKey() + ".hint")));
		}
		r.add(new SettingRow.Header("vanadium.section.windowsInput"));
		r.add(toggle(c, "borderlessFlipOptimization").enabledWhen(() -> Win32DisplayRuntime.IS_WINDOWS));
		r.add(toggle(c, "windowsLowLatencyRuntime").enabledWhen(() -> Win32DisplayRuntime.IS_WINDOWS));
		mouseOptions(r, c);
	}

	private static void rendering(List<SettingRow> r, VanadiumConfig c, VanillaVideoOptions vanilla) {
		r.add(new SettingRow.Header("vanadium.section.terrainEngine"));
		toggles(r, c, "terrainEngineEnabled");
		r.add(toggle(c, "terrainAnimateOnlyVisibleTextures").dependsOn("terrainEngineEnabled", () -> c.terrainEngineEnabled));
		r.add(new SettingRow.Header("vanadium.section.chunkBuilding"));
		vanilla.add(r, vanilla.options.prioritizeChunkUpdates());
		r.add(slider(c, "chunkBuilderThreads", 0, 32, 1, v -> switch (v.intValue()) {
			case 0 -> text("vanadium.ui.auto");
			case 1 -> text("vanadium.unit.thread", v.intValue());
			default -> text("vanadium.unit.threads", v.intValue());
		}));
		r.add(slider(c, "maxSectionUploadsPerFrameMs", 1, 32, 1, v -> text("vanadium.unit.milliseconds", v.intValue())));
		r.add(SettingRow.Header.advanced("vanadium.section.terrainDrawing"));
		r.add(toggle(c, "terrainMultiDraw").dependsOn("terrainEngineEnabled", () -> c.terrainEngineEnabled));
		r.add(toggle(c, "terrainDirectionalFaceCulling").dependsOn("terrainEngineEnabled", () -> c.terrainEngineEnabled));
		toggles(r, c, "terrainBitmaskMeshing", "terrainDirectMeshing");
		r.add(toggle(c, "terrainFogOcclusion").dependsOn("terrainEngineEnabled", () -> c.terrainEngineEnabled));
		r.add(toggle(c, "terrainAsyncGraphUpdates").dependsOn("terrainEngineEnabled", () -> c.terrainEngineEnabled));
		toggles(r, c, "terrainFastTranslucentSort", "terrainPrefixSumBiomeBlend");
		r.add(toggle(c, "terrainFastFrustumAndGrid").dependsOn("terrainEngineEnabled", () -> c.terrainEngineEnabled));
		r.add(toggle(c, "terrainVulkanMeshShaders").dependsOn("terrainEngineEnabled", () -> c.terrainEngineEnabled));
		r.add(toggle(c, "terrainVulkanGpuCulling").dependsOn(
			() -> !c.terrainEngineEnabled ? "terrainEngineEnabled" : "terrainVulkanMeshShaders",
			() -> c.terrainEngineEnabled && c.terrainVulkanMeshShaders));
		r.add(SettingRow.Header.advanced("vanadium.section.backend"));
		toggles(r, c, "backendGlDispatchCache", "backendGlNoErrorContext", "backendVulkanDispatchCache",
			"backendVulkanBufferViewCache", "backendVulkanModernGpu");
	}

	static SettingRow tearFreeFallback(VanadiumConfig config) {
		return toggle(config, "backendVulkanTearFreeUncapped").enabledWhen(VulkanModernCapabilities::canSwitchTearFree);
	}

	private static String presentModeKey() {
		return "vanadium.present." + VulkanModernCapabilities.presentMode().name().toLowerCase(Locale.ROOT);
	}

	private static void mouseOptions(List<SettingRow> r, VanadiumConfig c) {
		r.add(new SettingRow.Header("vanadium.section.mouse"));
		SettingRow.Toggle raw = toggle(c, "windowsBufferedRawMouseInput");
		SettingRow.Toggle resample = toggle(c, "windowsMouseResampling");
		if (RenderPlatform.supportsRawMouseInput()) {
			resample.dependsOn("windowsBufferedRawMouseInput", () -> c.windowsBufferedRawMouseInput);
		}
		String reason = null;
		if (!Win32DisplayRuntime.IS_WINDOWS) reason = "windows";
		else if (!Win32BufferedRawMouse.isSupported()) reason = "unavailable";
		else if (!RenderPlatform.supportsRawMouseInput()) reason = "sdl";
		else if (!RenderPlatform.isRawMouseInputEnabled(net.minecraft.client.Minecraft.getInstance())) reason = "disabled";
		if (reason != null) {
			Component explanation = Component.translatable("vanadium.tooltip.windowsBufferedRawMouseInput." + reason);
			raw.disable(explanation);
			if (!reason.equals("sdl")) resample.disable(explanation);
		}
		r.add(raw);
		r.add(resample);
		r.add(toggle(c, "highPollingRateWarning").enabledWhen(() -> Win32DisplayRuntime.IS_WINDOWS));
		r.add(new SettingRow.Stat("vanadium.stat.mousePollingRate", () -> {
			int hz = com.vanadium.platform.PollingRateService.displayedHz();
			return hz > 0
				? text("vanadium.stat.mousePollingRate.value", String.format(Locale.ROOT, "%,d", hz))
				: text("vanadium.stat.mousePollingRate.idle");
		}, () -> com.vanadium.platform.PollingRateService.displayedHz() > 0 ? colors.text : colors.secondary)
			.hintWhen(() -> Component.translatable("vanadium.stat.mousePollingRate.hint")));
	}

	private static void gui(List<SettingRow> r, VanadiumConfig c, VanillaVideoOptions vanilla) {
		r.add(new SettingRow.Header("vanadium.section.gui"));
		r.add(new SettingRow.Action("jumpScale", h -> h.jump(GENERAL, "options.guiScale")));
		vanilla.add(r, vanilla.options.menuBackgroundBlurriness());
		r.add(new SettingRow.Action("jumpHud", h -> h.jump(DIAGNOSTICS, "vanadium.section.overlay")));
		toggles(r, c, "guiHudRefreshPacing", "guiHudLayerReplay");
		r.add(new SettingRow.Header("vanadium.section.items"));
		toggles(r, c, "guiAnimatedItemBaking", "guiGlintRateLimit");
		r.add(slider(c, "guiGlintFps", 10, 240, 5, v -> text("vanadium.unit.fps", v.intValue()))
			.dependsOn("guiGlintRateLimit", () -> c.guiGlintRateLimit));
		r.add(SettingRow.Header.advanced("vanadium.section.textLayers"));
		toggles(r, c, "guiLayerIndexing", "guiFastLtrText", "guiMergeTextDecorations", "guiSkipTextTranslucencySort");
		r.add(SettingRow.Header.advanced("vanadium.section.fontAtlas"));
		toggles(r, c, "guiFontAtlasResizing");
		r.add(choice(c, "guiFontAtlasSize", ATLAS_SIZES, v -> text("vanadium.unit.pixels", v))
			.dependsOn("guiFontAtlasResizing", () -> c.guiFontAtlasResizing));
		r.add(SettingRow.Header.advanced("vanadium.section.experimental"));
		toggles(r, c, "guiHudFrameCache");
	}

	private static void culling(List<SettingRow> r, VanadiumConfig c) {
		r.add(new SettingRow.Header("vanadium.section.conductor"));
		toggles(r, c, "conductorEnabled");
		r.add(slider(c, "conductorTargetFps", 30, 240, 5, v -> text("vanadium.unit.fps", v.intValue()))
			.dependsOn("conductorEnabled", () -> c.conductorEnabled));
		r.add(new SettingRow.Stat("vanadium.stat.conductor", () -> !c.conductorEnabled ? text("vanadium.ui.off")
			: ConductorRuntime.stage() == 0 ? text("vanadium.conductor.full")
			: text("vanadium.conductor.stage", ConductorRuntime.stage(), FrameConductor.LAST), () -> colors.ink));
		r.add(new SettingRow.Header("vanadium.section.drawDistances"));
		r.add(new SettingRow.Note(Component.translatable("vanadium.note.distance")));
		r.add(new SettingRow.Action("jumpEntity", host -> host.jump(QUALITY, "options.entityDistanceScaling")));
		toggles(r, c, "drawDistanceLimits");
		for (String field : List.of("drawDistancePlayers", "drawDistanceNameTags", "drawDistanceMobs", "drawDistanceDetails",
				"drawDistanceBlockEntities", "drawDistanceSignText", "drawDistanceParticles")) {
			boolean particles = field.equals("drawDistanceParticles");
			var row = slider(c, field, DrawDistancePolicy.MIN, DrawDistancePolicy.MAX, 4, v -> text("vanadium.unit.blocks", v.intValue()))
				.dependsOn(() -> particles && c.drawDistanceLimits ? "particleCulling" : "drawDistanceLimits",
					() -> c.drawDistanceLimits && (!particles || c.particleCulling));
			disableIfReplaced(row, switch (field) {
				case "drawDistanceParticles" -> "QuadParticleCullingMixin";
				default -> "";
			});
			r.add(row);
		}
		r.add(new SettingRow.Action("resetDistances", SettingRow.Host::resetDistances));
		r.add(new SettingRow.Header("vanadium.section.occlusion"));
		toggles(r, c, "entityOcclusionCulling", "blockEntityOcclusionCulling");
		r.add(SettingRow.Header.advanced("vanadium.section.modelDrawing"));
		toggles(r, c, "entityRendererDirectCache", "blockEntityRendererDirectCache",
			"entityGpuInstancing");
		r.add(new SettingRow.Header("vanadium.section.blocks"));
		toggles(r, c, "blockStateCulling");
		r.add(choice(c, "leavesCullingMode", List.of(VanadiumConfig.LeavesCullingMode.values()),
			m -> text("vanadium.leaves." + m.name().toLowerCase(Locale.ROOT))));
		r.add(slider(c, "leavesCullingDepth", 1, 4, 1, v -> text(v.intValue() == 1 ? "vanadium.unit.block" : "vanadium.unit.blocks", v.intValue()))
			.dependsOn("leavesCullingMode", () -> c.leavesCullingMode == VanadiumConfig.LeavesCullingMode.DEPTH));
		r.add(new SettingRow.Header("vanadium.section.faces"));
		toggles(r, c, "signTextBackfaceCulling", "itemFrameCulling", "paintingBackfaceCulling", "weatherCulling", "cloudFaceCulling");
		r.add(new SettingRow.Header("vanadium.section.particles"));
		toggles(r, c, "particleCulling", "particleOcclusionCulling", "particleLightmapCache", "particleGpuInstancing");
		r.add(choice(c, "maxParticlesPerSheet", PARTICLE_CAPS, v -> String.format(Locale.ROOT, "%,d", v)));
	}

	private static void engine(List<SettingRow> r, VanadiumConfig c) {
		r.add(new SettingRow.Header("vanadium.section.compat"));
		r.add(new SettingRow.Action("jumpHealth", host -> host.jump(DIAGNOSTICS, "vanadium.section.health")));
		if (JavaSettingsHint.available()) {
			r.add(new SettingRow.Header("vanadium.section.java"));
			r.add(new SettingRow.Action("javaAdvice", JavaSettingsHint::review));
		}
		r.add(new SettingRow.Header("vanadium.section.memory"));
		toggles(r, c, "memoryCompactBlockStates", "memoryFreeSpriteMipmaps", "memoryDeduplicateShapes",
			"memoryDeduplicateModels", "memoryLeakGuard", "memoryTrimNativeBuffers");
		r.add(new SettingRow.Header("vanadium.section.loading"));
		toggles(r, c, "loadingNonBlockingReload", "loadingSkipTitleFade",
			"loadingSkipLevelLoadDelay", "loadingFastIpPing");
		r.add(new SettingRow.Header("vanadium.section.storage"));
		toggles(r, c, "engineParallelChunkLoading", "engineSkipUnchangedChunkSaves");
		r.add(SettingRow.Header.advanced("vanadium.section.engine"));
		toggles(r, c, "engineFastLighting", "engineFastChunkLookup", "engineFastCollisions",
			"engineFastEntityLookup", "engineFastPalettedStorage");
		r.add(SettingRow.Header.advanced("vanadium.section.generation"));
		toggles(r, c, "engineFastWorldgenNoise", "engineFastBiomeLookup");
		r.add(SettingRow.Header.advanced("vanadium.section.scheduling"));
		toggles(r, c, "engineWorkerPriorityIsolation", "engineIdleShortCircuits", "engineTickSpreading");
		r.add(SettingRow.Header.advanced("vanadium.section.clientUpdates"));
		toggles(r, c, "engineLightmapCaching", "engineSoundListenerThrottle", "engineDebugHudCache");
		r.add(SettingRow.Header.advanced("vanadium.section.network"));
		toggles(r, c, "networkFlushConsolidation", "networkFastVarInt");
	}

	private static SettingRow.Toggle cameraToggle(VanadiumConfig config, String field, String mixin) {
		SettingRow.Toggle row = toggle(config, field);
		disableIfReplaced(row, mixin);
		return row;
	}

	/** Greys a row out while another mod does its job. */
	private static void disableIfReplaced(SettingRow.OptionRow<?> row, String mixin) {
		String blocker = MixinHealth.stoodDown().get(mixin);
		if (blocker != null && !blocker.isBlank() && !"config".equals(blocker)) {
			row.disable(FabricLoader.getInstance().isModLoaded(blocker)
				? Component.translatable("vanadium.status.visuals.mod", VisualsRuntime.modDisplayName(blocker))
				: Component.translatable("vanadium.status.replaced"));
		}
	}

	private static void visuals(List<SettingRow> r, VanadiumConfig c, VanillaVideoOptions vanilla) {
		r.add(new SettingRow.Header("vanadium.section.preset"));
		vanilla.add(r, vanilla.options.graphicsPreset());
		if (com.vanadium.visuals.IrisCompatService.INSTANCE
				.hasShaderMenu(RenderPlatform.deviceBackendName())) {
			r.add(new SettingRow.Action("irisShaders", host -> {
				if (host instanceof VanadiumSettingsScreen screen) screen.openShaderPacks();
			}));
		}
		r.add(new SettingRow.Action("jumpQuality", host -> host.jump(QUALITY, "")));
		r.add(new SettingRow.Header("vanadium.section.camera"));
		vanilla.camera(r);
		r.add(cameraToggle(c, "visualSmoothFov", "CameraSmoothFovMixin"));
		r.add(cameraToggle(c, "visualSmoothEyeHeight", "CameraSmoothEyeHeightMixin"));
		r.add(cameraToggle(c, "visualSmoothThirdPersonCamera", "CameraSmoothZoomMixin"));

		if (VisualsRuntime.externalShadersActive()) {
			r.add(new SettingRow.Stat("vanadium.stat.builtInVisuals",
				() -> text("vanadium.status.visuals.shaderPack"), () -> UiTheme.WARN));
		}
		r.add(new SettingRow.Header("vanadium.section.atmosphere"));
		toggles(r, c, "visualSmoothFog", "visualGradientDithering");
		r.add(slider(c, "visualDitherStrength", 0.0, 2.0, 0.05, v -> String.format(Locale.ROOT, "x%.2f", v))
			.dependsOn("visualGradientDithering", () -> c.visualGradientDithering));
		toggles(r, c, "visualAtmosphericHorizon", "visualUnderwaterClarity");
		r.add(new SettingRow.Header("vanadium.section.lighting"));
		StandDownPolicy.Reason dynBlocker = VisualsRuntime.dynamicLightsBlocker();
		SettingRow.Toggle dynToggle = toggle(c, "visualDynamicLights");
		SettingRow.OptionRow<?> dynInterval = slider(c, "visualDynamicLightsUpdateIntervalMs", 0, 100, 4,
			v -> text("vanadium.unit.milliseconds", v.intValue()))
			.dependsOn("visualDynamicLights", () -> dynBlocker == null && c.visualDynamicLights);
		if (dynBlocker != null) {
			Component reason = standDownComponent(dynBlocker);
			// Keep toggle interactive if currently On so the player can still switch it Off;
			// lock once Off so a blocked feature cannot be switched On.
			dynToggle.allowSwitchOff(reason);
			dynInterval.disable(reason);
		}
		r.add(dynToggle);
		r.add(dynInterval);
		StandDownPolicy.Reason heldBlocker = VisualsRuntime.heldWorldLightBlocker();
		SettingRow.Toggle heldToggle = toggle(c, "visualHeldWorldLight");
		SettingRow.OptionRow<?> heldRadius = slider(c, "visualHeldWorldLightRadius", 4.0, 12.0, 0.5,
			v -> text("vanadium.unit.blocks", String.format(Locale.ROOT, "%.1f", v)))
			.dependsOn("visualHeldWorldLight", () -> heldBlocker == null && c.visualHeldWorldLight);
		SettingRow.OptionRow<?> heldStrength = slider(c, "visualHeldWorldLightStrength", 0.25, 1.0, 0.05,
			v -> String.format(Locale.ROOT, "%.0f%%", v.doubleValue() * 100.0))
			.dependsOn("visualHeldWorldLight", () -> heldBlocker == null && c.visualHeldWorldLight);
		if (heldBlocker != null) {
			Component reason = standDownComponent(heldBlocker);
			heldToggle.allowSwitchOff(reason);
			heldRadius.disable(reason);
			heldStrength.disable(reason);
		}
		r.add(heldToggle);
		r.add(heldRadius);
		r.add(heldStrength);
		toggles(r, c, "visualEnhancedAmbientOcclusion");
		r.add(slider(c, "visualAoStrength", 0.5, 1.5, 0.02, v -> String.format(Locale.ROOT, "%.2f", v))
			.dependsOn("visualEnhancedAmbientOcclusion", () -> c.visualEnhancedAmbientOcclusion));
		SettingRow.Toggle smoothEntityToggle = toggle(c, "visualSmoothEntityLighting");
		if (dynBlocker != null) {
			smoothEntityToggle.allowSwitchOff(standDownComponent(dynBlocker));
		}
		r.add(smoothEntityToggle);
		toggles(r, c, "visualSmoothLightmap");
		r.add(new SettingRow.Header("vanadium.section.terrainVisuals"));
		r.add(new SettingRow.Action("jumpFade", host -> host.jump(QUALITY, "options.chunkFade")));
		toggles(r, c, "visualSmoothChunkFade");
		r.add(slider(c, "visualChunkFadeDurationSeconds", 0.0, 2.0, 0.05,
			v -> text("vanadium.unit.seconds", String.format(Locale.ROOT, "%.2f", v)))
			.dependsOn("visualSmoothChunkFade", () -> c.visualSmoothChunkFade));
	}

	private static void diagnostics(List<SettingRow> r, VanadiumConfig c, VanillaVideoOptions vanilla) {
		r.add(new SettingRow.Header("vanadium.section.live"));
		r.add(new SettingRow.Stat("vanadium.stat.sample", SettingsTab::sampleStatus, () -> colors.secondary));
		r.add(SettingRow.frametimeGraph());
		r.add(new SettingRow.Stat("vanadium.stat.fps", () -> VisualsDiagnostics.frameText().fps(), () -> colors.text));
		r.add(new SettingRow.Stat("vanadium.stat.onePercentLow", () -> VisualsDiagnostics.frameText().onePercentLow(),
			() -> lowColor(VisualsDiagnostics.snapshot().onePercentLowFps())));
		r.add(new SettingRow.Stat("vanadium.stat.hitches", VisualsDiagnostics::hitchText, () -> {
			var stats = VisualsDiagnostics.gameplayHitches();
			return stats == null ? colors.secondary : stats.count() > 0 ? UiTheme.WARN : UiTheme.GOOD;
		}).hintWhen(() -> {
			var stats = VisualsDiagnostics.gameplayHitches();
			return stats == null ? Component.translatable("vanadium.stat.hitches.idle")
				: Component.translatable("vanadium.stat.hitches.hint", String.format(Locale.ROOT, "%.2f", 1500.0 / stats.rate()));
		}).withTimeline(VisualsDiagnostics::gameplayTimeline));
		r.add(new SettingRow.Action("jumpRecord", h -> h.jump(DIAGNOSTICS, "vanadium.section.recording")));
		r.add(new SettingRow.Action("jumpHud", h -> h.jump(DIAGNOSTICS, "vanadium.section.overlay")));
		r.add(new SettingRow.Action("jumpHealth", h -> h.jump(DIAGNOSTICS, "vanadium.section.health")));
		r.add(new SettingRow.Action("copyReport", host -> reviewText(host, buildDiagnosticsReport(c))));
		r.add(SettingRow.Header.advanced("vanadium.section.jump"));
		r.add(new SettingRow.Action("jumpFrames", h -> h.jump(DIAGNOSTICS, "vanadium.section.frames")));
		r.add(new SettingRow.Action("jumpInput", h -> h.jump(DIAGNOSTICS, "vanadium.section.inputStats")));
		r.add(new SettingRow.Action("jumpRuntime", h -> h.jump(DIAGNOSTICS, "vanadium.section.runtime")));
		r.add(new SettingRow.Header("vanadium.section.recording"));
		r.add(new SettingRow.Stat("vanadium.stat.recorder", PerformanceRecorder::status, () -> PerformanceRecorder.recording() ? UiTheme.GOOD : colors.text));
		r.add(new SettingRow.Action("record", (row, host) -> {
			if (Minecraft.getInstance().level == null && !PerformanceRecorder.recording()) row.flash(Component.translatable("vanadium.recording.world"), 3000L);
			else PerformanceRecorder.toggle();
		}).labelledBy(() -> Component.translatable(PerformanceRecorder.recording() ? "vanadium.action.saveLog" : "vanadium.action.startLog", shortcut(c.performanceLogKey))));
		r.add(new SettingRow.Action("openRecordings", host -> PerformanceRecorder.openFolder()));
		r.add(new SettingRow.Header("vanadium.section.stutters"));
		toggles(r, c, "stutterRecorder");
		r.add(new SettingRow.Stat("vanadium.stat.recording", SettingsTab::captureStatus, () -> colors.text)
			.hintWhen(() -> {
				var capture = VisualsDiagnostics.capture();
				return capture == null || capture.worst().isEmpty()
					? Component.translatable("vanadium.tooltip.stutterRecorder")
					: Component.literal(captureReport(capture, VisualsDiagnostics.pinned()));
			}));
		r.add(new SettingRow.Action("pin", (row, host) -> {
			boolean ok = VisualsDiagnostics.pinRecent();
			row.flash(Component.translatable(ok ? "vanadium.ui.pinned" : "vanadium.ui.noHistory"), 3000L);
		}).labelledBy(() -> Component.translatable("vanadium.action.pin", shortcut(c.pinStutterKey))));
		r.add(new SettingRow.Action("inspect", host -> {
			var capture = VisualsDiagnostics.capture();
			if (capture == null || capture.worst().isEmpty()) host.details(List.of(new SettingRow.Note(Component.translatable("vanadium.ui.noHistory"))));
			else reviewText(host, captureReport(capture, VisualsDiagnostics.pinned()));
		}));
		r.add(SettingRow.Header.advanced("vanadium.section.keys"));
		r.add(shortcutChoice(c, "performanceLogKey", () -> c.pinStutterKey));
		r.add(shortcutChoice(c, "pinStutterKey", () -> c.performanceLogKey));
		r.add(new SettingRow.Header("vanadium.section.overlay"));
		toggles(r, c, "diagnosticsHudOverlay");
		r.add(toggle(c, "diagnosticsHudGraph").dependsOn("diagnosticsHudOverlay", () -> c.diagnosticsHudOverlay));
		r.add(choice(c, "diagnosticsHudCorner", List.of(VanadiumConfig.DiagnosticsHudCorner.values()),
			corner -> text("vanadium.hud.corner." + corner.name().toLowerCase(Locale.ROOT)))
			.dependsOn("diagnosticsHudOverlay", () -> c.diagnosticsHudOverlay));
		r.add(choice(c, "diagnosticsHudScale", List.of(VanadiumConfig.DiagnosticsHudScale.values()),
			scale -> text("vanadium.hud.scale." + scale.name().toLowerCase(Locale.ROOT)))
			.dependsOn("diagnosticsHudOverlay", () -> c.diagnosticsHudOverlay));
		r.add(new SettingRow.Action("previewHud", SettingRow.Host::previewHud));
		r.add(SettingRow.Header.advanced("vanadium.section.frames"));
		r.add(new SettingRow.Stat("vanadium.stat.median", () -> VisualsDiagnostics.frameText().median(), () -> colors.text));
		r.add(new SettingRow.Stat("vanadium.stat.pointOnePercentLow", () -> VisualsDiagnostics.frameText().pointOnePercentLow(),
			() -> VisualsDiagnostics.snapshot().hasPointOnePercentLow()
				? lowColor(VisualsDiagnostics.snapshot().pointOnePercentLowFps()) : colors.secondary)
			.hintWhen(() -> Component.translatable("vanadium.stat.low.hint")));
		r.add(new SettingRow.Stat("vanadium.stat.p99", () -> VisualsDiagnostics.frameText().p99(), () -> {
			var snap = VisualsDiagnostics.snapshot();
			if (snap.samples() == 0) {
				return colors.secondary;
			}
			int target = VisualsDiagnostics.targetFps(Minecraft.getInstance());
			return UiTheme.frameTimeColor((float) snap.p99Ms(), target > 0 ? 1000f / target : 0f);
		}));
		r.add(SettingRow.Header.advanced("vanadium.section.inputStats"));
		r.add(new SettingRow.Note(Component.translatable("vanadium.note.sampling")));
		r.add(new SettingRow.Action("jumpTimer", h -> h.jump(PACING, "framePacerSubMsTimer")));
		r.add(new SettingRow.Stat("vanadium.stat.inputJitter", () -> {
			String value = VisualsDiagnostics.inputJitter();
			return value == null ? text("vanadium.stat.inputJitter.idle") : value;
		}, () -> colors.text).hintWhen(() -> Component.translatable("vanadium.stat.inputJitter.hint")));
		r.add(new SettingRow.Stat("vanadium.stat.mouseAge",
			() -> inputTime(VisualsDiagnostics.inputTiming().mouseAgeMs()), () -> colors.text)
			.hintWhen(() -> {
				var timing = VisualsDiagnostics.inputTiming();
				return Component.translatable("vanadium.stat.mouseAge.hint", timing.lateFrames(), timing.motionFrames());
			}));
		r.add(new SettingRow.Stat("vanadium.stat.tickGap",
			() -> inputTime(VisualsDiagnostics.inputTiming().tickGapMs()), () -> colors.text)
			.hintWhen(() -> {
				var timing = VisualsDiagnostics.inputTiming();
				return Component.translatable("vanadium.stat.tickGap.hint", timing.polls(), timing.keyEvents(),
					inputTime(timing.pollCostMs()));
			}));
		r.add(new SettingRow.Stat("vanadium.stat.motionGap", () -> {
			var peak = VisualsDiagnostics.motionPeak();
			return peak == null ? text("vanadium.stat.inputJitter.idle") : milliseconds(peak.gapMs());
		}, () -> colors.text).hintWhen(() -> {
			var peak = VisualsDiagnostics.motionPeak();
			return peak == null ? Component.translatable("vanadium.stat.motionGap.idle")
				: Component.translatable("vanadium.stat.motionGap.hint", milliseconds(peak.frameMs()), milliseconds(peak.motionMs()));
		}).withMotionTimeline(VisualsDiagnostics::motionTimeline));
		r.add(SettingRow.Header.advanced("vanadium.section.runtime"));
		r.add(new SettingRow.Stat("vanadium.stat.backend", VisualsDiagnostics::backendName, () -> colors.text));
		r.add(new SettingRow.Stat("vanadium.stat.pacer", VanadiumPacerRuntime::statusLine, () -> colors.text));
		r.add(new SettingRow.Stat("vanadium.stat.lowLatency", () -> RenderPlatform.vulkanLowLatencyLabel(c.backendVulkanLowLatency),
			() -> colors.text));
		r.add(new SettingRow.Stat("vanadium.stat.capture", CaptureOptimizationService::statusLabel,
			() -> CaptureOptimizationService.isCaptureActive() ? UiTheme.GOOD : colors.secondary));
		r.add(new SettingRow.Stat("vanadium.stat.windowsRuntime", Win32DisplayRuntime::diagnosticsSummary, () -> colors.text));
		r.add(new SettingRow.Stat("vanadium.stat.memorySaved", () -> {
			MemoryPressurePolicy.Snapshot mem = MemoryPressurePolicy.snapshot();
			double mb = (mem.reclaimedNativeBytes() + mem.reclaimedHeapEstimateBytes()) / (1024.0 * 1024.0);
			return text("vanadium.status.memorySaved", String.format(Locale.ROOT, "%.1f", mb),
				String.format(Locale.ROOT, "%,d", mem.dedupSavedObjects()),
				mem.worldUnloadSweeps() + mem.resourceReloadSweeps());
		}, () -> UiTheme.GOOD));
		r.add(SettingRow.Header.advanced("vanadium.section.culling"));
		// The built-in provider only collects rendered section counts while the HUD is enabled.
		r.add(new SettingRow.Stat("vanadium.stat.visibleSections",
			() -> visibilityCount("LevelExtractorCullingMixin", c.diagnosticsHudOverlay, VanadiumVisibilityProvider::visibleSectionCount),
			() -> colors.text)
			.hintWhen(() -> !c.diagnosticsHudOverlay ? Component.translatable("vanadium.stat.visibleSections.hint") : null));
		r.add(new SettingRow.Stat("vanadium.stat.occludedEntities",
			() -> visibilityCount("EntityOcclusionMixin", c.entityOcclusionCulling, VanadiumVisibilityProvider::occludedEntityCount),
			() -> colors.text));
		r.add(new SettingRow.Stat("vanadium.stat.occludedBlockEntities",
			() -> visibilityCount("BlockEntityOcclusionMixin", c.blockEntityOcclusionCulling, VanadiumVisibilityProvider::occludedBlockEntityCount),
			() -> colors.text));
		r.add(new SettingRow.Action("jumpCull", h -> h.jump(CULLING, "entityOcclusionCulling")));
		r.add(new SettingRow.Header("vanadium.section.health"));
		r.add(new SettingRow.Stat("vanadium.stat.mixins",
			() -> text("vanadium.status.mixins", MixinHealth.confirmedApplied().size(), MixinHealth.stoodDown().size(), MixinHealth.failed().size()),
			() -> MixinHealth.hasAnyFailure() ? UiTheme.BAD : UiTheme.GOOD));
		r.add(new SettingRow.Stat("vanadium.stat.failedMixins", () -> names(MixinHealth.failed().keySet()),
			() -> MixinHealth.hasAnyFailure() ? UiTheme.BAD : colors.secondary));
		r.add(new SettingRow.Stat("vanadium.stat.shaderPack",
			() -> text(VisualsRuntime.externalShadersActive() ? "vanadium.status.shaderPackActive" : "vanadium.status.none"),
			() -> VisualsRuntime.externalShadersActive() ? UiTheme.WARN : colors.secondary));
		r.add(new SettingRow.Stat("vanadium.stat.dynamicLights", SettingsTab::dynamicLightsStatus,
			() -> VisualsRuntime.dynamicLightsStandDown() != null ? UiTheme.WARN
				: (VisualsRuntime.dynamicLights() ? colors.text : colors.secondary)));
		r.add(new SettingRow.Stat("vanadium.stat.heldWorldLight", SettingsTab::heldWorldLightStatus,
			() -> VisualsRuntime.heldWorldLightStandDown() != null ? UiTheme.WARN
				: (VisualsRuntime.heldWorldLight() ? UiTheme.GOOD : colors.secondary)));
		r.add(new SettingRow.Action("healthDetails", h -> {
			List<SettingRow> report = new ArrayList<>();
			report.add(new SettingRow.Note(Component.translatable("vanadium.note.health")));
			MixinHealth.failed().keySet().stream().sorted().forEach(name ->
				report.add(new SettingRow.Note(Component.translatable("vanadium.health.failed", name))));
			MixinHealth.stoodDown().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
				report.add(new SettingRow.Note(Component.translatable("vanadium.health.skipped", entry.getKey(), entry.getValue()))));
			h.details(report);
		}));
		if (JavaSettingsHint.available()) r.add(new SettingRow.Action("javaAdvice", JavaSettingsHint::review));
	}

	private static void reviewText(SettingRow.Host host, String report) {
		host.details(List.of(new SettingRow.Action("copyText", h -> Minecraft.getInstance().keyboardHandler.setClipboard(report))
			.withFeedback("vanadium.action.copyReport.copied", 2000L), new SettingRow.Note(Component.literal(report))));
	}

	private static String sampleStatus() {
		if (Minecraft.getInstance().level == null) return text("vanadium.recording.world");
		var sample = VisualsDiagnostics.snapshot();
		if (sample.samples() == 0) return text("vanadium.ui.collecting");
		return text("vanadium.ui.frozen", Math.round(sample.samples() * sample.meanMs() / 1000), sample.samples());
	}

	private static final List<List<Integer>> SHORTCUTS = java.util.stream.IntStream.rangeClosed(0, 12)
		.mapToObj(other -> java.util.stream.IntStream.rangeClosed(0, 12)
			.filter(n -> n == 0 || n != other).boxed().toList()).toList();

	private static String shortcut(int key) {
		return key == 0 ? text("vanadium.ui.off") : "Ctrl+Shift+F" + key;
	}

	/** Choices exclude the other shortcut. A single-row reset can still reclaim its default key. */
	static void resolveShortcutReset(VanadiumConfig c, String field) {
		if (c.performanceLogKey == 0 || c.performanceLogKey != c.pinStutterKey) return;
		if ("pinStutterKey".equals(field)) c.performanceLogKey = 0;
		if ("performanceLogKey".equals(field)) c.pinStutterKey = 0;
	}

	private static SettingRow shortcutChoice(VanadiumConfig c, String field, java.util.function.IntSupplier other) {
		return new SettingRow.Choice<>(new Binding.Config<Integer>(c, field, SettingsTab::shortcut),
			() -> SHORTCUTS.get(Math.clamp(other.getAsInt(), 0, 12)));
	}

	/**
	 * Keep one group per page. Promote groups with direct label matches, and list those rows
	 * first within their group. Ties keep the normal page and row order.
	 */
	static List<SettingRow> search(String query, VanadiumConfig c, VanillaVideoOptions vanilla, Map<SettingsTab, Integer> matches) {
		return search(query, tab -> tab.rows(c, vanilla), matches);
	}

	static List<SettingRow> search(String query, Function<SettingsTab, List<SettingRow>> rowSource, Map<SettingsTab, Integer> matches) {
		String trimmed = query.trim();
		if (trimmed.isEmpty()) return List.of();
		String[] words = trimmed.split("\\s+");
		List<SettingRow> results = new ArrayList<>();
		List<SettingRow> indirect = new ArrayList<>();
		List<SettingRow> found = new ArrayList<>();
		for (SettingsTab tab : ALL_TABS) {
			String page = tab.titleComponent().getString() + " " + tab.id;
			String section = "";
			found.clear();
			int labels = 0;
			for (SettingRow row : rowSource.apply(tab)) {
				if (row instanceof SettingRow.Header header) {
					section = header.headerText();
					continue;
				}
				if (row instanceof SettingRow.Note) continue;
				String label = row.titleText();
				if (label == null) continue;
				if (matchesAllWords(words, label, null, null, null)) {
					found.add(labels++, row);
				} else {
					Component description = row.searchText();
					String descText = description == null ? null : description.getString();
					if (matchesAllWords(words, page, section, label, descText)) {
						found.add(row);
					}
				}
			}
			if (!found.isEmpty()) {
				List<SettingRow> group = labels > 0 ? results : indirect;
				group.add(new SettingRow.Header(tab.titleComponent()));
				group.addAll(found);
				matches.put(tab, found.size());
			}
		}
		results.addAll(indirect);
		return results;
	}

	private static boolean matchesAllWords(String[] words, String f0, String f1, String f2, String f3) {
		for (String word : words) {
			boolean hit = (f0 != null && UiTheme.indexOfIgnoreCase(f0, word, 0) >= 0)
				|| (f1 != null && UiTheme.indexOfIgnoreCase(f1, word, 0) >= 0)
				|| (f2 != null && UiTheme.indexOfIgnoreCase(f2, word, 0) >= 0)
				|| (f3 != null && UiTheme.indexOfIgnoreCase(f3, word, 0) >= 0);
			if (!hit) {
				return false;
			}
		}
		return true;
	}

	enum FilterKind { MODIFIED, RESTART, SHADERS }

	/**
	 * Returns every option row matching {@code filter} across all pages, grouped under one header
	 * per page (invoked by {@code :modified}, {@code :restart}, {@code :shaders}, and clickable toolbar status).
	 */
	static List<SettingRow> searchFiltered(FilterKind filter, VanadiumConfig c, VanillaVideoOptions vanilla,
			Map<SettingsTab, Integer> matches, Predicate<String> restartPending, Predicate<String> shaderPending) {
		return searchFiltered(filter, tab -> tab.rows(c, vanilla), matches, restartPending, shaderPending);
	}

	static List<SettingRow> searchFiltered(FilterKind filter, Function<SettingsTab, List<SettingRow>> rowSource,
			Map<SettingsTab, Integer> matches, Predicate<String> restartPending, Predicate<String> shaderPending) {
		List<SettingRow> results = new ArrayList<>();
		List<SettingRow> found = new ArrayList<>();
		for (SettingsTab tab : ALL_TABS) {
			found.clear();
			for (SettingRow row : rowSource.apply(tab)) {
				if (row instanceof SettingRow.OptionRow<?> option) {
					String id = option.binding.id();
					boolean isRestart = option.gate() == SettingRow.OptionRow.Gate.RESTART && restartPending.test(id);
					boolean isShader = option.gate() == SettingRow.OptionRow.Gate.SHADER && shaderPending.test(id);
					boolean match = switch (filter) {
						case MODIFIED -> option.binding.modified() || isRestart || isShader;
						case RESTART -> isRestart;
						case SHADERS -> isShader;
					};
					if (match) {
						found.add(option);
					}
				}
			}
			if (!found.isEmpty()) {
				results.add(new SettingRow.Header(tab.titleComponent()));
				results.addAll(found);
				matches.put(tab, found.size());
			}
		}
		return results;
	}

	private static String captureStatus() {
		var capture = VisualsDiagnostics.capture();
		if (capture == null) return text("vanadium.stat.inputJitter.idle");
		String state = text(VisualsDiagnostics.pinned() ? "vanadium.recorder.saved" : "vanadium.recorder.recent");
		return text("vanadium.recorder.summary", state, capture.count(), Math.round(capture.seconds()));
	}

	static String captureReport(StutterRecorder.Capture capture, boolean pinned) {
		var result = new StringBuilder(String.format(Locale.ROOT, "%s recording (%.1f s), %d long frames",
			pinned ? "Pinned" : "Recent", capture.seconds(), capture.count()));
		for (var hitch : capture.worst()) {
			result.append(String.format(Locale.ROOT, "\n%.1f s ago, %.2f ms", hitch.agoSeconds(), hitch.frameMs()));
			int start = result.length();
			if (hitch.gc()) result.append(" | GC observed");
			appendTiming(result, "packets", hitch.packetMs());
			appendTiming(result, "terrain", hitch.terrainMs());
			appendTiming(result, "image wait", hitch.acquireMs());
			appendTiming(result, "pipeline compilation", hitch.pipelineMs());
			if (result.length() == start) result.append(" | no clear contributor");
			if (hitch.inputAgeMs() >= 0) result.append(String.format(Locale.ROOT, " | input age %.2f ms", hitch.inputAgeMs()));
		}
		if (capture.count() > 0) result.append("\nTimings can overlap. Input age ends at the game frame boundary.");
		return result.toString();
	}

	private static void appendTiming(StringBuilder result, String name, float ms) {
		if (ms >= 0.1f) result.append(String.format(Locale.ROOT, " | %s %.2f ms", name, ms));
	}

	/** Builds a concise, plain-text diagnostics report suitable for pasting into support channels. */
	static String buildDiagnosticsReport(VanadiumConfig c) {
		String vanadiumVersion = VanadiumApi.get().map(VanadiumApi.Service::version).orElse("unknown");
		String mcVersion = net.minecraft.SharedConstants.getCurrentVersion().name();
		String os = System.getProperty("os.name", "unknown") + " (" + System.getProperty("os.arch", "?") + ")";
		String javaVer = System.getProperty("java.version", "?");
		int cpuThreads = Runtime.getRuntime().availableProcessors();
		int modCount = FabricLoader.getInstance().getAllMods().size();
		VisualsDiagnostics.FrameText ft = VisualsDiagnostics.frameText();
		String shaderPack = VisualsRuntime.externalShadersActive() ? "Active" : "None";
		String mixins = MixinHealth.confirmedApplied().size() + " applied, "
			+ MixinHealth.stoodDown().size() + " stood down, "
			+ MixinHealth.failed().size() + " failed";
		String failed = MixinHealth.hasAnyFailure() ? String.join(", ", MixinHealth.failed().keySet()) : "None";
		String jitter = VisualsDiagnostics.inputJitter();
		var timing = VisualsDiagnostics.inputTiming();
		var peak = VisualsDiagnostics.motionPeak();
		var capture = VisualsDiagnostics.capture();
		var snapshot = VisualsDiagnostics.snapshot();
		return formatDiagnosticsReport(
			vanadiumVersion, mcVersion, VisualsDiagnostics.backendName(),
			os, javaVer, cpuThreads, modCount,
			ft.fps(), ft.median(), ft.onePercentLow(), ft.pointOnePercentLow(), ft.p99(),
			VanadiumPacerRuntime.statusLine(),
			RenderPlatform.vulkanLowLatencyLabel(c.backendVulkanLowLatency),
			CaptureOptimizationService.statusLabel(),
			mixins, failed, shaderPack,
			dynamicLightsStatus(), heldWorldLightStatus()
		) + String.format(Locale.ROOT, "\nGameplay window %.1f s (%d frames)",
			snapshot.samples() * snapshot.meanMs() / 1000, snapshot.samples())
			+ (capture == null ? "" : "\n" + captureReport(capture, VisualsDiagnostics.pinned()))
			+ (jitter == null ? "" : "\nInput timing jitter (p99): " + jitter)
			+ (timing.motionFrames() == 0 ? "" : "\nMouse event age (p95)  " + milliseconds(timing.mouseAgeMs())
				+ "  Late motion frames  " + timing.lateFrames() + "/" + timing.motionFrames())
			+ (!Double.isFinite(timing.tickGapMs()) ? "" : "\nPre-tick gap (p95)  " + milliseconds(timing.tickGapMs())
				+ "  Extra polls  " + timing.polls() + "  Key events  " + timing.keyEvents()
				+ "  Poll time (p95)  " + inputTime(timing.pollCostMs()))
			+ (peak == null ? "" : "\nPeak motion gap  " + milliseconds(peak.gapMs())
				+ " (frame " + milliseconds(peak.frameMs()) + ", motion " + milliseconds(peak.motionMs()) + ")")
			+ (VisualsDiagnostics.gameplayHitches() == null ? "" : "\nLong frames (10 s)  " + VisualsDiagnostics.hitchText());
	}

	private static String inputTime(double ms) {
		return Double.isFinite(ms) ? milliseconds(ms) : text("vanadium.stat.inputJitter.idle");
	}

	private static String milliseconds(double ms) {
		return String.format(Locale.ROOT, "%.2f ms", ms);
	}

	static String formatDiagnosticsReport(String vanadiumVersion, String mcVersion, String backend,
			String os, String javaVer, int cpuThreads, int modCount,
			String fps, String median, String onePercentLow, String pointOnePercentLow, String p99,
			String pacer, String lowLatency, String capture, String mixins, String failedMixins,
			String shaderPack, String dynamicLights, String heldWorldLight) {
		return "Vanadium " + vanadiumVersion + " (MC " + mcVersion + ")\n"
			+ "System: " + os + " | Java " + javaVer + " | " + cpuThreads + " CPU threads | " + modCount + " mods\n"
			+ "Backend: " + backend + "\n"
			+ "Performance: FPS " + fps + " | med " + median + " | 1% " + onePercentLow
			+ " | 0.1% " + pointOnePercentLow + " | p99 " + p99 + "\n"
			+ "Pacing: " + pacer + " | Low Latency: " + lowLatency + " | Capture: " + capture + "\n"
			+ "Mixins: " + mixins + " (Failed: " + failedMixins + ")\n"
			+ "Visuals: Shaders=" + shaderPack + " | DynamicLights=" + dynamicLights + " | HeldWorldLight=" + heldWorldLight;
	}

	/** One screen visit. Bindings read live values even when navigation rebuilds the rows. */
	static final class Changes {
		private final Binding<?>[] bindings;
		private final Object[] openingValues;
		private Integer badge;

		Changes(List<SettingRow> rows, VanadiumSettingsScreen.UndoState opening) {
			int n = 0;
			for (int i = 0, len = rows.size(); i < len; i++) {
				if (rows.get(i) instanceof SettingRow.OptionRow<?>) n++;
			}
			this.bindings = new Binding<?>[n];
			this.openingValues = new Object[n];
			int idx = 0;
			for (int i = 0, len = rows.size(); i < len; i++) {
				if (rows.get(i) instanceof SettingRow.OptionRow<?> option) {
					bindings[idx] = option.binding;
					openingValues[idx] = option.binding.valueIn(opening);
					idx++;
				}
			}
		}

		void refresh() {
			int count = 0;
			for (int i = 0; i < bindings.length; i++) {
				if (!bindings[i].equalsValue(openingValues[i])) {
					count++;
				}
			}
			badge = count == 0 ? null : count;
		}

		Integer badge() {
			return badge;
		}
	}

	private static void toggles(List<SettingRow> rows, VanadiumConfig c, String... fields) {
		for (String f : fields) {
			rows.add(toggle(c, f));
		}
	}

	private static SettingRow.Toggle toggle(VanadiumConfig c, String field) {
		return new SettingRow.Toggle(new Binding.Config<>(c, field, ON_OFF_FORMAT));
	}

	private static <T> SettingRow.OptionRow<T> choice(VanadiumConfig c, String field, List<T> values, Function<T, String> format) {
		return new SettingRow.Choice<>(new Binding.Config<>(c, field, format), values);
	}

	private static SettingRow.OptionRow<Number> slider(VanadiumConfig c, String field, double min, double max, double step, Function<Number, String> format) {
		Binding.Config<Number> binding = new Binding.Config<>(c, field, format);
		return new SettingRow.Slider<>(binding, SettingRow.SliderModel.range(min, max, step, binding.isIntField()), false);
	}

	private static String text(String key, Object... args) {
		return Component.translatable(key, args).getString();
	}

	private static Component standDownComponent(StandDownPolicy.Reason reason) {
		return switch (reason.kind()) {
			case SHADER_PACK -> Component.translatable("vanadium.status.visuals.shaderPack");
			case HOOKS -> Component.translatable("vanadium.status.visuals.shaderHooks");
			case MOD -> Component.translatable("vanadium.status.visuals.mod", VisualsRuntime.modDisplayName(reason.modId()));
		};
	}

	private static String dynamicLightsStatus() {
		StandDownPolicy.Reason reason = VisualsRuntime.dynamicLightsStandDown();
		if (reason != null) {
			return standDownComponent(reason).getString();
		}
		return VisualsRuntime.dynamicLights()
			? text("vanadium.status.lightEmitters", DynamicLightTracker.emitterCount())
			: text("vanadium.ui.off");
	}

	private static String heldWorldLightStatus() {
		StandDownPolicy.Reason reason = VisualsRuntime.heldWorldLightStandDown();
		if (reason != null) {
			return standDownComponent(reason).getString();
		}
		if (!VisualsRuntime.heldWorldLight()) {
			return text("vanadium.ui.off");
		}
		return text(HeldWorldLightTracker.isEmitting() ? "vanadium.status.heldLightEmitting" : "vanadium.status.heldLightReady");
	}

	private static String visibilityCount(String mixin, boolean enabled, ToIntFunction<VanadiumVisibilityProvider> count) {
		int value = VisualsDiagnostics.cullingStat(mixin, enabled, count);
		return value < 0 ? text("vanadium.status.unavailable") : String.format(Locale.ROOT, "%,d", value);
	}

	private static String names(java.util.Collection<String> values) {
		return values.isEmpty() ? text("vanadium.status.none") : String.join(", ", values);
	}

	private static int lowColor(double fps) {
		return UiTheme.lowFpsColor(fps, VisualsDiagnostics.targetFps(Minecraft.getInstance()), colors.secondary);
	}
}
