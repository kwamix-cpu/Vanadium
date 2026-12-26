package com.vanadium.visuals;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.config.VanadiumConfig;
import com.vanadium.core.tuning.SetupRules;
import com.vanadium.core.tuning.SpeedTrial;
import com.vanadium.platform.RenderPlatform;
import com.vanadium.render.gui.GuiFeatures;
import com.vanadium.render.pacing.NativeFrameLimit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;

/**
 * Tries Vanadium's features on the player's own PC and turns off those that cost frames there. Which ones do
 * depends on the graphics card, its driver and the other mods. Render thread.
 */
public final class SpeedTest {
	private static final SystemToast.SystemToastId TOAST = new SystemToast.SystemToastId(5000L);
	/** For the menu and the first message to go away. */
	private static final long LEAD_IN_NS = 7_000_000_000L;
	private static final int CROWD = 50;
	/** Drawing the world and the interface. Each takes effect at once. */
	static final List<String> ALWAYS = List.of("terrainMultiDraw", "terrainDirectionalFaceCulling", "terrainFogOcclusion",
		"terrainAnimateOnlyVisibleTextures", "guiLayerIndexing", "guiFastLtrText", "guiMergeTextDecorations", "guiAnimatedItemBaking",
		"guiHudLayerReplay", "guiSkipTextTranslucencySort", "engineTickSpreading", "framePacerEnabled", "framePacerLowLatency",
		"framePacerSubMsTimer");
	/** These pay off near many entities, so an empty place says nothing about them. */
	static final List<String> CROWDS = List.of("entityOcclusionCulling", "entityRendererDirectCache", "entityGpuInstancing", "conductorEnabled");
	/** These change the picture. Only for players who asked for the most frames. */
	static final List<String> LOOKS = List.of("visualCrispMipmaps", "visualSmoothEntityLighting", "visualSmoothLightmap", "visualDynamicLights");

	private static boolean armed;
	private static long startAt;
	private static SpeedTrial trial;

	private SpeedTest() {}

	/** Starts once the menus are closed. Returns why it cannot, or null. */
	public static Component start() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.level == null) return Component.translatable("vanadium.speedTest.world");
		if (minecraft.options.enableVsync().get() || VanadiumCommon.config().extendedFpsLimit > 0
				|| minecraft.options.framerateLimit().get() < NativeFrameLimit.cutoff(minecraft.options)) {
			return Component.translatable("vanadium.speedTest.capped");
		}
		if (PerformanceRecorder.recording()) PerformanceRecorder.stop(false);
		cancel();
		armed = true;
		startAt = 0;
		return null;
	}

	/** Stops a running test and puts every setting back. */
	public static void cancel() {
		armed = false;
		if (trial == null) return;
		trial.cancel();
		trial = null;
		toast("vanadium.speedTest.stopped", Component.translatable("vanadium.speedTest.stopped.hint"));
	}

	/** At the start of every frame. */
	public static void frame() {
		if (!armed && trial == null) return;
		Minecraft minecraft = Minecraft.getInstance();
		boolean playing = minecraft.level != null && minecraft.player != null && !RecorderGame.menuOpen(minecraft)
			&& minecraft.isWindowActive() && !minecraft.isPaused();
		long now = System.nanoTime();
		if (trial == null) {
			if (!playing) {
				startAt = 0;
				if (minecraft.level == null) armed = false;
			} else if (startAt == 0) {
				startAt = now + LEAD_IN_NS;
				toast("vanadium.speedTest.started", Component.translatable("vanadium.speedTest.started.hint"));
			} else if (now >= startAt) {
				armed = false;
				trial = new SpeedTrial(candidates(VanadiumCommon.config(), minecraft.level.getEntityCount()), SpeedTest::turn);
			}
			return;
		}
		if (!playing) {
			cancel();
		} else if (!trial.frame(now)) {
			SpeedTrial done = trial;
			trial = null;
			finish(done);
		}
	}

	static List<String> candidates(VanadiumConfig config, int entities) {
		List<String> all = new ArrayList<>(ALWAYS);
		if (entities >= CROWD) all.addAll(CROWDS);
		if (SetupRules.Goal.MAX_FPS.name().equals(config.setupGoal)) all.addAll(LOOKS);
		all.removeIf(key -> !isOn(config, key));
		return all;
	}

	private static boolean isOn(VanadiumConfig config, String key) {
		try {
			return VanadiumConfig.class.getField(key).getBoolean(config);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void turn(String key, boolean on) {
		try {
			VanadiumConfig.class.getField(key).setBoolean(VanadiumCommon.config(), on);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
		VisualsRuntime.invalidate();
		if (key.startsWith("gui")) GuiFeatures.init();
		if (key.equals("visualCrispMipmaps")) RenderPlatform.refreshBlockAtlasAnisotropy();
	}

	private static void finish(SpeedTrial done) {
		List<String> found = done.found();
		if (found.isEmpty()) {
			toast("vanadium.speedTest.nothing", Component.translatable("vanadium.speedTest.nothing.hint"));
		} else {
			VanadiumCommon.saveConfig();
			SpeedTrial.Result whole = done.results().getLast();
			String names = found.stream().map(key -> Component.translatable("vanadium.option." + key).getString()).collect(Collectors.joining(", "));
			toast(Component.translatable("vanadium.speedTest.faster", fps(whole.onNs()), fps(whole.offNs())),
				Component.translatable("vanadium.speedTest.faster.hint", names));
		}
		save(PerformanceRecorder.about("Vanadium speed test", new PcMonitor(Thread.currentThread())) + report(done));
	}

	static String report(SpeedTrial done) {
		StringBuilder out = new StringBuilder("\nTurned off: ").append(done.found().isEmpty() ? "nothing" : String.join(", ", done.found()))
			.append("\n\n== FPS with each feature on and off ==\n   test     on    off   gain  faster  feature\n");
		for (SpeedTrial.Result r : done.results()) {
			out.append(String.format(Locale.ROOT, "%7s %6s %6s %+5.1f%%  %2d of %d  %s%n", r.stage().name().toLowerCase(Locale.ROOT), fps(r.onNs()), fps(r.offNs()),
				r.gain() * 100, r.wins(), r.pairs(), String.join(", ", r.keys())));
		}
		return out.toString();
	}

	private static String fps(double frameNs) {
		return Long.toString(Math.round(1e9 / frameNs));
	}

	private static void save(String text) {
		Path file = PerformanceRecorder.folder().resolve("speed-test-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")) + ".txt");
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, text);
			VanadiumCommon.LOGGER.info("Saved a speed test to {}", file.getFileName());
		} catch (IOException e) {
			VanadiumCommon.LOGGER.warn("Could not save the speed test", e);
		}
	}

	private static void toast(String title, Component text) {
		toast(Component.translatable(title), text);
	}

	private static void toast(Component title, Component text) {
		SystemToast.add(RecorderGame.toasts(Minecraft.getInstance()), TOAST, title, text);
	}
}
