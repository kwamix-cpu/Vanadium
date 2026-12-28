package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import com.vanadium.visuals.VisualsDiagnostics;
import com.vanadium.core.pacing.FrameBudgetPacer;
import com.vanadium.core.pacing.FramePacketBudget;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.vanadium.render.pacing.PacketProcessorBudgetAccess;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.PacketProcessor;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Spreads bursty client chunk/light packet and task storms across adjacent render frames inside
 * {@link Minecraft#runTick(boolean)} while preserving strict FIFO packet-before-task ordering,
 * wall-clock escalation to unbounded catch-up drain, and immediate unbounded drain during loading,
 * pause, disconnect, or resource reload.
 *
 * <p>Scoped strictly to {@code Minecraft.runTick}'s {@code processQueuedPackets()} and
 * {@code runAllTasks()} call sites so {@code managedBlock}, {@code clearClientLevel},
 * {@code clearDownloadedResourcePacks}, and the integrated server thread are never affected.
 */
@Mixin(Minecraft.class)
abstract class MinecraftTaskPacingMixin {
	@Shadow public @Nullable ClientLevel level;
	@Shadow private volatile boolean pause;
	@Shadow private @Nullable CompletableFuture<Void> pendingReload;

	@Unique private int vanadium$ticksDueThisFrame;
	@Unique private boolean vanadium$packetsDeferredThisFrame;
	@Unique private boolean vanadium$escalatedThisFrame;
	@Unique private long vanadium$taskDeadlineNs;
	@Unique private final BooleanSupplier vanadium$keepBudgeting = this::vanadium$canBudgetClientQueue;
	@Unique private final BooleanSupplier vanadium$pollNextTask = this::vanadium$pollOneTask;

	@Unique
	private boolean vanadium$pollOneTask() {
		return (Object) this instanceof BlockableEventLoopInvoker loop && loop.vanadium$pollTask();
	}

	@ModifyExpressionValue(
		method = "runTick",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/DeltaTracker$Timer;advanceGameTime(J)I"
		)
	)
	private int vanadium$captureTicksDue(int ticks) {
		this.vanadium$ticksDueThisFrame = ticks;
		return ticks;
	}

	@Unique
	private boolean vanadium$canBudgetClientQueue() {
		Minecraft mc = (Minecraft) (Object) this;
		if (!VanadiumCommon.config().framePacerEnabled
			|| this.level == null
			|| this.pause
			|| this.pendingReload != null
			|| mc.gui == null
			|| mc.gui.overlay() != null
			|| !((Object) this instanceof BlockableEventLoopInvoker loop)
			|| loop.vanadium$shouldRunAllTasks()) {
			return false;
		}
		Screen screen = mc.gui.screen();
		if (screen == null) {
			return true;
		}
		return !(screen instanceof PauseScreen
			|| screen instanceof LevelLoadingScreen
			|| screen instanceof ProgressScreen
			|| screen instanceof GenericMessageScreen
			|| screen instanceof DisconnectedScreen
			|| screen instanceof ConnectScreen);
	}

	@WrapOperation(
		method = "runTick",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/network/PacketProcessor;processQueuedPackets()V"
		)
	)
	private void vanadium$paceQueuedPackets(PacketProcessor processor, Operation<Void> original) {
		FrameBudgetPacer budget = VanadiumPacerRuntime.budget();
		budget.beginOptionalWork(vanadium$ticksDueThisFrame, VanadiumCommon.config().framePacerAdaptiveUploadBudget
			&& vanadium$canBudgetClientQueue());
		boolean record = VisualsDiagnostics.recording();
		boolean stallTrack = FrameStallDiagnostics.isEnabled();
		boolean measure = record || stallTrack || (budget.sharingOptionalWork() && processor instanceof PacketProcessorBudgetAccess a
			&& a.vanadium$hasQueuedPackets());
		long start = measure ? System.nanoTime() : 0L;
		try {
			vanadium$drainPackets(processor, original);
		} finally {
			if (measure) {
				long elapsed = System.nanoTime() - start;
				budget.chargeOptional(elapsed);
				if (record) VisualsDiagnostics.packetsProcessed(elapsed);
				if (stallTrack) FrameStallDiagnostics.addPacketNs(elapsed);
			}
		}
	}

	@Unique
	private void vanadium$drainPackets(PacketProcessor processor, Operation<Void> original) {
		this.vanadium$packetsDeferredThisFrame = false;
		this.vanadium$escalatedThisFrame = false;
		this.vanadium$taskDeadlineNs = Long.MAX_VALUE;
		FrameBudgetPacer frameBudget = VanadiumPacerRuntime.budget();
		FramePacketBudget packetBudget = VanadiumPacerRuntime.packetBudget();
		boolean tick = this.vanadium$ticksDueThisFrame > 0;
		if (!(processor instanceof PacketProcessorBudgetAccess budgeted) || !vanadium$canBudgetClientQueue()) {
			packetBudget.clearBacklog();
			original.call(processor);
			return;
		}
		if (tick && !FramePacketBudget.sliceTickBurst(frameBudget, this.vanadium$ticksDueThisFrame, packetBudget.hasBacklog())) {
			packetBudget.clearBacklog();
			if (FrameStallDiagnostics.isEnabled()) {
				budgeted.vanadium$processQueuedPacketsBudgeted(Long.MAX_VALUE, Long.MAX_VALUE, this.vanadium$keepBudgeting, true);
			} else {
				original.call(processor);
			}
			return;
		}
		if (!budgeted.vanadium$hasQueuedPackets()) {
			// Leave backlog state for vanadium$paceRunAllTasks so standalone task bursts can escalate.
			return;
		}
		long nowNs = System.nanoTime();
		long budgetNs = tick
			? packetBudget.computeTickBudgetNs(frameBudget, nowNs)
			: packetBudget.computeBudgetNs(frameBudget, nowNs);
		if (budgetNs == Long.MAX_VALUE) {
			this.vanadium$escalatedThisFrame = true;
			packetBudget.recordEscalationDrain();
			if (FrameStallDiagnostics.isEnabled()) {
				budgeted.vanadium$processQueuedPacketsBudgeted(Long.MAX_VALUE, Long.MAX_VALUE, this.vanadium$keepBudgeting, tick);
			} else {
				original.call(processor);
			}
			packetBudget.observeDrainDuration(System.nanoTime() - nowNs);
			return;
		}
		long deadlineNs = nowNs + budgetNs;
		long hardDeadlineNs = Math.max(deadlineNs, nowNs + FramePacketBudget.MAX_BUDGETED_SLICE_NS);
		this.vanadium$taskDeadlineNs = deadlineNs;
		boolean hasRemaining = budgeted.vanadium$processQueuedPacketsBudgeted(deadlineNs, hardDeadlineNs, this.vanadium$keepBudgeting, tick);
		long endNs = System.nanoTime();
		packetBudget.observeDrainDuration(endNs - nowNs);
		this.vanadium$packetsDeferredThisFrame = hasRemaining;
		if (hasRemaining) {
			packetBudget.observeDrainResult(true, endNs);
			if (tick) {
				packetBudget.observeTickDeferred();
			}
		}
	}

	@WrapOperation(
		method = "runTick",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/Minecraft;runAllTasks()V"
		)
	)
	private void vanadium$paceRunAllTasks(Minecraft instance, Operation<Void> original) {
		FrameBudgetPacer frameBudget = VanadiumPacerRuntime.budget();
		FramePacketBudget packetBudget = VanadiumPacerRuntime.packetBudget();
		int ticksDue = this.vanadium$ticksDueThisFrame;
		this.vanadium$ticksDueThisFrame = 0;
		// Queued tasks must never overtake a deferred chunk, including on tick frames.
		if (this.vanadium$packetsDeferredThisFrame) {
			return;
		}
		boolean stallDiag = FrameStallDiagnostics.isEnabled();
		if (ticksDue > 1 || (ticksDue == 1 && !frameBudget.sharingOptionalWork()) || !vanadium$canBudgetClientQueue() || this.vanadium$escalatedThisFrame) {
			packetBudget.clearBacklog();
			long diagStart = stallDiag ? System.nanoTime() : 0L;
			original.call(instance);
			if (diagStart != 0L) FrameStallDiagnostics.addTaskNs(System.nanoTime() - diagStart);
			return;
		}
		if (!((Object) instance instanceof BlockableEventLoopInvoker loop)) {
			packetBudget.clearBacklog();
			long diagStart = stallDiag ? System.nanoTime() : 0L;
			original.call(instance);
			if (diagStart != 0L) FrameStallDiagnostics.addTaskNs(System.nanoTime() - diagStart);
			return;
		}
		boolean measure = frameBudget.sharingOptionalWork() && !loop.vanadium$pendingRunnables().isEmpty();
		long start = (measure || stallDiag) ? System.nanoTime() : 0L;
		try {
			if (packetBudget.drainTasks(frameBudget, this.vanadium$taskDeadlineNs,
					loop.vanadium$pendingRunnables(), this.vanadium$pollNextTask, this.vanadium$keepBudgeting)) {
				original.call(instance);
			}
		} finally {
			if (start != 0L) {
				long elapsed = System.nanoTime() - start;
				if (measure) frameBudget.chargeOptional(elapsed);
				if (stallDiag) FrameStallDiagnostics.addTaskNs(elapsed);
			}
		}
	}
}
