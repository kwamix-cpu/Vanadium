package com.gauntlet.mixin.client.engine;

import com.gauntlet.GauntletCommon;
import com.gauntlet.visuals.VisualsDiagnostics;
import com.gauntlet.core.pacing.FrameBudgetPacer;
import com.gauntlet.core.pacing.FramePacketBudget;
import com.gauntlet.render.pacing.GauntletPacerRuntime;
import com.gauntlet.render.pacing.PacketProcessorBudgetAccess;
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

	@Unique private int gauntlet$ticksDueThisFrame;
	@Unique private boolean gauntlet$packetsDeferredThisFrame;
	@Unique private boolean gauntlet$escalatedThisFrame;
	@Unique private long gauntlet$taskDeadlineNs;
	@Unique private final BooleanSupplier gauntlet$keepBudgeting = this::gauntlet$canBudgetClientQueue;
	@Unique private final BooleanSupplier gauntlet$pollNextTask = this::gauntlet$pollOneTask;

	@Unique
	private boolean gauntlet$pollOneTask() {
		return ((BlockableEventLoopInvoker) (Object) this).gauntlet$pollTask();
	}

	@ModifyExpressionValue(
		method = "runTick",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/DeltaTracker$Timer;advanceGameTime(J)I"
		)
	)
	private int gauntlet$captureTicksDue(int ticks) {
		this.gauntlet$ticksDueThisFrame = ticks;
		return ticks;
	}

	@Unique
	private boolean gauntlet$canBudgetClientQueue() {
		Minecraft mc = (Minecraft) (Object) this;
		if (!GauntletCommon.config().framePacerEnabled
			|| this.level == null
			|| this.pause
			|| this.pendingReload != null
			|| mc.gui == null
			|| mc.gui.overlay() != null
			|| ((BlockableEventLoopInvoker) (Object) this).gauntlet$shouldRunAllTasks()) {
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
	private void gauntlet$paceQueuedPackets(PacketProcessor processor, Operation<Void> original) {
		FrameBudgetPacer budget = GauntletPacerRuntime.budget();
		budget.beginOptionalWork(gauntlet$ticksDueThisFrame, GauntletCommon.config().framePacerAdaptiveUploadBudget
			&& gauntlet$canBudgetClientQueue());
		boolean record = VisualsDiagnostics.recording();
		boolean measure = record || (budget.sharingOptionalWork() && processor instanceof PacketProcessorBudgetAccess a
			&& a.gauntlet$hasQueuedPackets());
		long start = measure ? System.nanoTime() : 0L;
		try {
			gauntlet$drainPackets(processor, original);
		} finally {
			if (measure) {
				long elapsed = System.nanoTime() - start;
				budget.chargeOptional(elapsed);
				if (record) VisualsDiagnostics.packetsProcessed(elapsed);
			}
		}
	}

	@Unique
	private void gauntlet$drainPackets(PacketProcessor processor, Operation<Void> original) {
		this.gauntlet$packetsDeferredThisFrame = false;
		this.gauntlet$escalatedThisFrame = false;
		this.gauntlet$taskDeadlineNs = Long.MAX_VALUE;
		FrameBudgetPacer frameBudget = GauntletPacerRuntime.budget();
		FramePacketBudget packetBudget = GauntletPacerRuntime.packetBudget();
		boolean tick = this.gauntlet$ticksDueThisFrame > 0;
		if (tick && !FramePacketBudget.sliceTickBurst(frameBudget, this.gauntlet$ticksDueThisFrame)) {
			packetBudget.clearBacklog();
			original.call(processor);
			return;
		}
		if (!(processor instanceof PacketProcessorBudgetAccess budgeted) || !gauntlet$canBudgetClientQueue()) {
			packetBudget.clearBacklog();
			original.call(processor);
			return;
		}
		if (!budgeted.gauntlet$hasQueuedPackets()) {
			// Leave backlog state for gauntlet$paceRunAllTasks so standalone task bursts can escalate.
			return;
		}
		long nowNs = System.nanoTime();
		long budgetNs = packetBudget.computeBudgetNs(frameBudget, nowNs);
		if (budgetNs == Long.MAX_VALUE) {
			this.gauntlet$escalatedThisFrame = true;
			packetBudget.recordEscalationDrain();
			original.call(processor);
			return;
		}
		long deadlineNs = nowNs + budgetNs;
		this.gauntlet$taskDeadlineNs = deadlineNs;
		boolean hasRemaining = budgeted.gauntlet$processQueuedPacketsBudgeted(deadlineNs, this.gauntlet$keepBudgeting, tick);
		this.gauntlet$packetsDeferredThisFrame = hasRemaining;
		if (hasRemaining) {
			packetBudget.observeDrainResult(true, System.nanoTime());
		}
	}

	@WrapOperation(
		method = "runTick",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/Minecraft;runAllTasks()V"
		)
	)
	private void gauntlet$paceRunAllTasks(Minecraft instance, Operation<Void> original) {
		FrameBudgetPacer frameBudget = GauntletPacerRuntime.budget();
		FramePacketBudget packetBudget = GauntletPacerRuntime.packetBudget();
		int ticksDue = this.gauntlet$ticksDueThisFrame;
		this.gauntlet$ticksDueThisFrame = 0;
		// Queued tasks must never overtake a deferred chunk, including on tick frames.
		if (this.gauntlet$packetsDeferredThisFrame) {
			return;
		}
		if (ticksDue > 1 || (ticksDue == 1 && !frameBudget.sharingOptionalWork()) || !gauntlet$canBudgetClientQueue() || this.gauntlet$escalatedThisFrame) {
			packetBudget.clearBacklog();
			original.call(instance);
			return;
		}
		BlockableEventLoopInvoker loop = (BlockableEventLoopInvoker) (Object) instance;
		boolean measure = frameBudget.sharingOptionalWork() && !loop.gauntlet$pendingRunnables().isEmpty();
		long start = measure ? System.nanoTime() : 0;
		try {
			if (packetBudget.drainTasks(frameBudget, this.gauntlet$taskDeadlineNs,
					loop.gauntlet$pendingRunnables(), this.gauntlet$pollNextTask, this.gauntlet$keepBudgeting)) {
				original.call(instance);
			}
		} finally {
			if (measure) frameBudget.chargeOptional(System.nanoTime() - start);
		}
	}
}
