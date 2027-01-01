package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.pacing.SubMsTimerMath;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.pacing.SubMsDeltaTrackerBridge;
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
@Mixin(value = DeltaTracker.Timer.class, priority = 500)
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

	@Unique private long vanadium$lastGameNs;
	@Unique private long vanadium$lastGameWallNs;
	@Unique private boolean vanadium$gameNsInit;
	@Unique private double vanadium$preciseResidual;
	@Unique private long vanadium$lastUiNs;
	@Unique private boolean vanadium$uiNsInit;
	@Unique private boolean vanadium$sampleTick;
	@Unique private boolean vanadium$sampleOrdinaryFrame;
	@Unique private final SubMsTimerMath.RenderDelay vanadium$renderDelay = new SubMsTimerMath.RenderDelay();

	@Override
	public long vanadium$lastGameNs() {
		return vanadium$gameNsInit ? vanadium$lastGameNs : 0L;
	}

	@Override
	public float vanadium$effectiveMspt() {
		return this.targetMsptProvider.apply(this.msPerTick);
	}

	/**
	 * @author Vanadium
	 * @reason Replaces cancellable {@code @Inject} to eliminate per-frame {@code CallbackInfoReturnable}
	 *         and boxed {@code Integer} allocations while preserving exact vanilla fallback.
	 */
	@Overwrite
	public int advanceGameTime(long currentMs) {
		vanadium$sampleTick = false;
		vanadium$sampleOrdinaryFrame = false;
		if (!VanadiumCommon.config().framePacerSubMsTimer) {
			vanadium$renderDelay.reset();
			vanadium$gameNsInit = false;
			VanadiumPacerRuntime.clearVisualClock();
			this.deltaTicks = (float) (currentMs - this.lastMs) / this.targetMsptProvider.apply(this.msPerTick);
			this.lastMs = currentMs;
			this.deltaTickResidual += this.deltaTicks;
			int ticks = (int) this.deltaTickResidual;
			this.deltaTickResidual -= (float) ticks;
			return ticks;
		}
		long wallNs = System.nanoTime();
		long sampleNs = SubMsTimerMath.monotonicSampleNs(
			VanadiumPacerRuntime.gameTimeSampleNs(wallNs), vanadium$lastGameNs, vanadium$gameNsInit);
		boolean wallAligned = vanadium$gameNsInit
			&& SubMsTimerMath.wallClockAgrees(currentMs, this.lastMs, wallNs, vanadium$lastGameWallNs);
		double elapsedMs = wallAligned
			? VanadiumPacerRuntime.quantizeGameElapsedMs(Math.max(0L, sampleNs - vanadium$lastGameNs) * 1.0e-6)
			: (double) (currentMs - this.lastMs);
		if (!wallAligned) {
			VanadiumPacerRuntime.resetVsyncQuantizerError();
		}
		VanadiumPacerRuntime.advanceVisualClock(wallNs, elapsedMs, wallAligned);
		vanadium$lastGameNs = sampleNs;
		vanadium$lastGameWallNs = wallNs;
		vanadium$gameNsInit = true;
		this.lastMs = currentMs;

		float targetMspt = this.targetMsptProvider.apply(this.msPerTick);
		double dt = elapsedMs / (double) targetMspt;
		this.deltaTicks = (float) dt;

		double residual = SubMsTimerMath.syncResidual(vanadium$preciseResidual, this.deltaTickResidual) + dt;
		int ticks = (int) residual;
		residual -= (double) ticks;
		vanadium$preciseResidual = residual;
		float fResidual = (float) residual;
		if (fResidual >= 1.0f) {
			fResidual = Math.nextDown(1.0f);
		}
		this.deltaTickResidual = fResidual;
		boolean realtime = wallAligned && sampleNs == wallNs && targetMspt == 50.0f;
		vanadium$sampleTick = realtime && ticks == 1;
		vanadium$sampleOrdinaryFrame = realtime && ticks == 0;
		return ticks;
	}

	// Only the normal, unpaused getter reads this field. Tick prediction, pause
	// snapshots and simulation all continue to read the unmodified residual.
	@ModifyExpressionValue(method = "getGameTimeDeltaPartialTick",
		at = @At(value = "FIELD", target = "Lnet/minecraft/client/DeltaTracker$Timer;deltaTickResidual:F"))
	private float vanadium$renderPartialTick(float residual) {
		return VanadiumPacerRuntime.renderPartialTick(this, residual);
	}

	/**
	 * @author Vanadium
	 * @reason Replaces cancellable {@code @Inject} to eliminate per-frame {@code CallbackInfo}
	 *         allocations while preserving exact vanilla fallback.
	 */
	@Overwrite
	public void advanceRealTime(long currentMs) {
		if (!VanadiumCommon.config().framePacerSubMsTimer) {
			vanadium$uiNsInit = false;
			vanadium$renderDelay.reset();
			this.realtimeDeltaTicks = (float) (currentMs - this.lastUiMs) / this.msPerTick;
			this.lastUiMs = currentMs;
			return;
		}
		long nowNs = System.nanoTime();
		// advanceRealTime follows acquisition, including on frames without a tick.
		if ((vanadium$sampleTick || vanadium$sampleOrdinaryFrame) && !paused && !frozen
				&& VanadiumPacerRuntime.canSampleRenderDelay(this, vanadium$sampleTick)) {
			long offset = VanadiumPacerRuntime.uncappedRenderOffsetNs(vanadium$renderDelay, deltaTickResidual,
				vanadium$lastGameWallNs, nowNs, vanadium$sampleTick);
			if (offset != 0) VanadiumPacerRuntime.applyRenderDelay(this, offset);
		} else {
			vanadium$renderDelay.reset();
		}
		vanadium$sampleTick = vanadium$sampleOrdinaryFrame = false;
		double elapsedMs = SubMsTimerMath.resolveElapsedMs(
			currentMs, this.lastUiMs, nowNs, vanadium$lastUiNs, vanadium$uiNsInit);
		vanadium$lastUiNs = nowNs;
		vanadium$uiNsInit = true;
		this.lastUiMs = currentMs;
		this.realtimeDeltaTicks = (float) (elapsedMs / (double) this.msPerTick);
	}
}
