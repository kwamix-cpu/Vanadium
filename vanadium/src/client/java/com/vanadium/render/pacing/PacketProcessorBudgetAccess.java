package com.vanadium.render.pacing;

import java.util.function.BooleanSupplier;

/** Duck interface on {@code net.minecraft.network.PacketProcessor} for frame-budgeted client draining. */
public interface PacketProcessorBudgetAccess {
	boolean vanadium$hasQueuedPackets();

	/**
	 * Drains queued packets in strict FIFO order while {@code System.nanoTime() < deadlineNs}
	 * (or unbounded if {@code deadlineNs == Long.MAX_VALUE}), always processing at least one
	 * packet when non-empty. If {@code keepBudgeting} flips {@code false} mid-drain (e.g.,
	 * disconnect, pause, reload, or loading screen), switches to unbounded drain immediately.
	 *
	 * @return {@code true} if packets remain queued after the deadline expired
	 */
	default boolean vanadium$processQueuedPacketsBudgeted(long deadlineNs, BooleanSupplier keepBudgeting, boolean tick) {
		long extra = tick
			? com.vanadium.core.pacing.FramePacketBudget.TICK_GAMEPLAY_TAIL_EXTRA_NS
			: com.vanadium.core.pacing.FramePacketBudget.GAMEPLAY_TAIL_EXTRA_NS;
		long hardDeadlineNs = deadlineNs <= Long.MAX_VALUE - extra ? deadlineNs + extra : Long.MAX_VALUE;
		return vanadium$processQueuedPacketsBudgeted(deadlineNs, hardDeadlineNs, keepBudgeting, tick);
	}

	boolean vanadium$processQueuedPacketsBudgeted(long deadlineNs, long hardDeadlineNs, BooleanSupplier keepBudgeting, boolean tick);
}
