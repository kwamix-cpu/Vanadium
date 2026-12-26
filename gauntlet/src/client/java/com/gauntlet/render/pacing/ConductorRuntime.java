package com.gauntlet.render.pacing;

import com.gauntlet.core.config.GauntletConfig;
import com.gauntlet.core.pacing.FrameConductor;
import com.gauntlet.visuals.VisualsDiagnostics;
import net.minecraft.client.Minecraft;

/** Feeds the {@link FrameConductor} real frames and hands its limits to the systems that spend them. Render thread only. */
public final class ConductorRuntime {
	private static final FrameConductor CONDUCTOR = new FrameConductor();
	private static Object level;

	private ConductorRuntime() {}

	/** Once per frame with a world in it. */
	public static void beginFrame(GauntletConfig cfg) {
		Minecraft mc = Minecraft.getInstance();
		if (!cfg.conductorEnabled || mc.level != level) {
			level = mc.level;
			CONDUCTOR.reset();
		}
		if (!cfg.conductorEnabled) {
			return;
		}
		// The game slows itself down in the background, and menus are not worth hiding things for.
		if (!mc.isWindowActive() || mc.gui.screen() != null) {
			CONDUCTOR.pause();
			return;
		}
		int cap = VisualsDiagnostics.targetFps(mc);
		CONDUCTOR.frame(System.nanoTime(), cap > 0 ? Math.min(cap, cfg.conductorTargetFps) : cfg.conductorTargetFps);
	}

	public static int stage() {
		return CONDUCTOR.stage();
	}

	public static FrameConductor.Stage limits() {
		return CONDUCTOR.limits();
	}

	/** Time to spend per frame on new chunks, in milliseconds. */
	public static int uploadMs(GauntletConfig cfg) {
		return Math.max(1, (int) Math.round(cfg.maxSectionUploadsPerFrameMs * CONDUCTOR.limits().uploadShare()));
	}
}
