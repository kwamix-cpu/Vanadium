package com.gauntlet.mixin.client.engine;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.pacing.SubMsTimerMath;
import com.gauntlet.render.pacing.GauntletPacerRuntime;
import com.gauntlet.render.pacing.SubMsDeltaTrackerBridge;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import it.unimi.dsi.fastutil.floats.FloatUnaryOperator;
import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Upgrades {@code DeltaTracker.Timer} from integer milliseconds ({@code Util.getMillis()}) to
 * monotonic nanosecond resolution so entity, weapon, projectile, and camera interpolation stays
 * completely smooth above 1,000 FPS instead of freezing for 0 ms and jumping by 1 ms.
 *
 * <p>Automatically falls back to caller-supplied millisecond deltas whenever a synthetic clock
 * (replay mods, tick warp, or debugger pauses) diverges from wall time.
 *
 * <p>On two-stage capped frames, game time is sampled at the frame pacer's stable sample point
 * instead of the wake time, so 20 Hz tick frames (which wake Stage 1 early but still present on
 * the fixed cadence) do not lag {@code partialTick} and judder camera/entity motion.
 */
@Mixin(DeltaTracker.Timer.class)
abstract class SubMsDeltaTrackerMixin implements SubMsDeltaTrackerBridge {
	@Shadow private float deltaTicks;
	@Shadow private float deltaTickResidual;
	@Shadow private float realtimeDeltaTicks;
	@Shadow private boolean paused;
	@Shadow private boolean frozen;
	@Shadow private long lastMs;
	@Shadow private long lastUiMs;
	@Shadow @Final private float msPerTick;
	@Shadow @Final private FloatUnaryOperator targetMsptProvider;

	@Unique private long gauntlet$lastGameNs;
	@Unique private long gauntlet$lastGameWallNs;
	@Unique private boolean gauntlet$gameNsInit;
	@Unique private double gauntlet$preciseResidual;
	@Unique private long gauntlet$lastUiNs;
	@Unique private boolean gauntlet$uiNsInit;
	@Unique private boolean gauntlet$sampleTick;
	@Unique private boolean gauntlet$sampleOrdinaryFrame;
	@Unique private final SubMsTimerMath.RenderDelay gauntlet$renderDelay = new SubMsTimerMath.RenderDelay();

	@Override
	public long gauntlet$lastGameNs() {
		return gauntlet$gameNsInit ? gauntlet$lastGameNs : 0L;
	}

	@Override
	public float gauntlet$effectiveMspt() {
		return this.targetMsptProvider.apply(this.msPerTick);
	}

	/**
	 * @author Gauntlet
	 * @reason Replaces cancellable {@code @Inject} to eliminate per-frame {@code CallbackInfoReturnable}
	 *         and boxed {@code Integer} allocations while preserving exact vanilla fallback.
	 */
	@Overwrite
	public int advanceGameTime(long currentMs) {
		gauntlet$sampleTick = false;
		gauntlet$sampleOrdinaryFrame = false;
		if (!GauntletCommon.config().framePacerSubMsTimer) {
			gauntlet$renderDelay.reset();
			gauntlet$gameNsInit = false;
			GauntletPacerRuntime.clearVisualClock();
			this.deltaTicks = (float) (currentMs - this.lastMs) / this.targetMsptProvider.apply(this.msPerTick);
			this.lastMs = currentMs;
			this.deltaTickResidual += this.deltaTicks;
			int ticks = (int) this.deltaTickResidual;
			this.deltaTickResidual -= (float) ticks;
			return ticks;
		}
		long wallNs = System.nanoTime();
		long sampleNs = SubMsTimerMath.monotonicSampleNs(
			GauntletPacerRuntime.gameTimeSampleNs(wallNs), gauntlet$lastGameNs, gauntlet$gameNsInit);
		boolean wallAligned = gauntlet$gameNsInit
			&& SubMsTimerMath.wallClockAgrees(currentMs, this.lastMs, wallNs, gauntlet$lastGameWallNs);
		double elapsedMs = wallAligned
			? GauntletPacerRuntime.quantizeGameElapsedMs(Math.max(0L, sampleNs - gauntlet$lastGameNs) * 1.0e-6)
			: (double) (currentMs - this.lastMs);
		if (!wallAligned) {
			GauntletPacerRuntime.resetVsyncQuantizerError();
		}
		GauntletPacerRuntime.advanceVisualClock(wallNs, elapsedMs, wallAligned);
		gauntlet$lastGameNs = sampleNs;
		gauntlet$lastGameWallNs = wallNs;
		gauntlet$gameNsInit = true;
		this.lastMs = currentMs;

		float targetMspt = this.targetMsptProvider.apply(this.msPerTick);
		double dt = elapsedMs / (double) targetMspt;
		this.deltaTicks = (float) dt;

		double residual = SubMsTimerMath.syncResidual(gauntlet$preciseResidual, this.deltaTickResidual) + dt;
		int ticks = (int) residual;
		residual -= (double) ticks;
		gauntlet$preciseResidual = residual;
		float fResidual = (float) residual;
		if (fResidual >= 1.0f) {
			fResidual = Math.nextDown(1.0f);
		}
		this.deltaTickResidual = fResidual;
		boolean realtime = wallAligned && sampleNs == wallNs && targetMspt == 50.0f;
		gauntlet$sampleTick = realtime && ticks == 1;
		gauntlet$sampleOrdinaryFrame = realtime && ticks == 0;
		return ticks;
	}

	// Only the normal, unpaused getter reads this field. Tick prediction, pause
	// snapshots and simulation all continue to read the unmodified residual.
	@ModifyExpressionValue(method = "getGameTimeDeltaPartialTick",
		at = @At(value = "FIELD", target = "Lnet/minecraft/client/DeltaTracker$Timer;deltaTickResidual:F"))
	private float gauntlet$renderPartialTick(float residual) {
		return GauntletPacerRuntime.renderPartialTick(this, residual);
	}

	/**
	 * @author Gauntlet
	 * @reason Replaces cancellable {@code @Inject} to eliminate per-frame {@code CallbackInfo}
	 *         allocations while preserving exact vanilla fallback.
	 */
	@Overwrite
	public void advanceRealTime(long currentMs) {
		if (!GauntletCommon.config().framePacerSubMsTimer) {
			gauntlet$uiNsInit = false;
			gauntlet$renderDelay.reset();
			this.realtimeDeltaTicks = (float) (currentMs - this.lastUiMs) / this.msPerTick;
			this.lastUiMs = currentMs;
			return;
		}
		long nowNs = System.nanoTime();
		// advanceRealTime follows acquisition, including on frames without a tick.
		if ((gauntlet$sampleTick || gauntlet$sampleOrdinaryFrame) && !paused && !frozen
				&& GauntletPacerRuntime.canSampleRenderDelay(this, gauntlet$sampleTick)) {
			long offset = GauntletPacerRuntime.uncappedRenderOffsetNs(gauntlet$renderDelay, deltaTickResidual,
				gauntlet$lastGameWallNs, nowNs, gauntlet$sampleTick);
			if (offset != 0) GauntletPacerRuntime.applyRenderDelay(this, offset);
		} else {
			gauntlet$renderDelay.reset();
		}
		gauntlet$sampleTick = gauntlet$sampleOrdinaryFrame = false;
		double elapsedMs = SubMsTimerMath.resolveElapsedMs(
			currentMs, this.lastUiMs, nowNs, gauntlet$lastUiNs, gauntlet$uiNsInit);
		gauntlet$lastUiNs = nowNs;
		gauntlet$uiNsInit = true;
		this.lastUiMs = currentMs;
		this.realtimeDeltaTicks = (float) (elapsedMs / (double) this.msPerTick);
	}
}
