package com.gauntlet.engine.client;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.memory.MemoryPressurePolicy;
import com.gauntlet.engine.StateInterning;
import com.gauntlet.platform.RenderPlatform;
import com.gauntlet.render.backend.ReusableSubListView;
import com.gauntlet.render.culling.DormantBlockEntityFilter;
import com.gauntlet.render.culling.EntityOcclusionManager;
import com.gauntlet.render.culling.FastShadowCache;
import com.gauntlet.render.culling.ParticleCullingManager;
import com.gauntlet.render.culling.RenderStatePool;
import com.gauntlet.render.culling.ShadowPiecesListPool;
import com.gauntlet.render.engine.RenderTypesEntityCache;
import com.gauntlet.render.gui.GuiBlitCache;
import com.gauntlet.render.gui.GuiItemStateCache;
import com.gauntlet.render.gui.GuiTooltipCache;
import com.gauntlet.render.gui.HudLayerReplay;
import com.gauntlet.render.gui.HudPacer;
import com.gauntlet.render.gui.WorldPreparedTextCache;
import com.gauntlet.render.instancing.InstancingPolicy;
import com.gauntlet.render.instancing.ModelGeometryCache;
import com.gauntlet.render.instancing.ModelInstancing;
import com.gauntlet.render.instancing.ParticleGpuFrame;
import com.gauntlet.render.terrain.UberGpuBufferHysteresis;
import com.gauntlet.visuals.DynamicLightTracker;
import com.gauntlet.visuals.HeldWorldLightTracker;

/**
 * Central lifecycle guard that actively prevents world-unload, server-switch, and resource-reload
 * memory leaks across Gauntlet's caches and vanilla client hooks.
 *
 * <p>Without explicit teardown on {@code Minecraft.clearClientLevel} and {@code ModelManager.apply},
 * static caches (occlusion level/frustum refs, GUI item state tables holding {@code LocalPlayer} and
 * {@code ClientLevel}, dynamic light level refs, transient model/state interning tables, oversized
 * Vulkan staging rings, and cached GPU samplers) can pin hundreds of megabytes of dead world data.
 *
 * <p>References to the previous level and model interning tables are released even when
 * {@code memoryLeakGuard} is off; that option only controls the full cache sweep.
 */
public final class MemoryLeakGuard {
	private MemoryLeakGuard() {}

	/** Called when leaving a world, switching dimensions/servers, or resetting level render data. */
	public static void onWorldUnload() {
		releaseLevelReferences();
		if (!GauntletCommon.config().memoryLeakGuard) {
			return;
		}
		EntityOcclusionManager.reset(null);
		ParticleCullingManager.reset();
		FastShadowCache.invalidate();
		DormantBlockEntityFilter.invalidate();
		WorldPreparedTextCache.invalidate();
		RenderTypesEntityCache.clear();
		UberGpuBufferHysteresis.clear();
		HeldWorldLightTracker.clear();
		RenderPlatform.onWorldUnload();
		StateInterning.trim();
		MemoryPressurePolicy.recordWorldUnloadSweep();
	}

	/** Called right after resource-pack model baking completes. */
	public static void onResourceReloadComplete() {
		// Model dedup tables and cross-tick item model render states must be cleared on every
		// resource reload regardless of whether the full memory-leak sweep is enabled.
		ModelInterning.onReloadComplete();
		InstancingPolicy.onResourceReload();
		GuiItemStateCache.clear();
		GuiBlitCache.clearAll();
		GuiTooltipCache.clear();
		HudLayerReplay.clearAll();
		if (!GauntletCommon.config().memoryLeakGuard) {
			return;
		}
		StateInterning.trim();
		FastShadowCache.invalidate();
		DormantBlockEntityFilter.invalidate();
		WorldPreparedTextCache.invalidate();
		RenderTypesEntityCache.clear();
		RenderPlatform.onResourceReloadComplete();
		MemoryPressurePolicy.recordResourceReloadSweep();
	}

	/** Drops static references that would otherwise keep the previous {@code ClientLevel} and player reachable. */
	private static void releaseLevelReferences() {
		ModelInstancing.clearDispatch();
		ModelGeometryCache.requestClear();
		ParticleGpuFrame.clear();
		RenderStatePool.clear();
		GuiItemStateCache.clear();
		GuiBlitCache.clearAll();
		GuiTooltipCache.clear();
		HudLayerReplay.clearAll();
		HudPacer.forget();
		ReusableSubListView.clearRing();
		DynamicLightTracker.clear();
		HeldWorldLightTracker.clear();
		FastShadowCache.releaseLevel();
		ParticleCullingManager.releaseLevel();
		ShadowPiecesListPool.clear();
	}
}
