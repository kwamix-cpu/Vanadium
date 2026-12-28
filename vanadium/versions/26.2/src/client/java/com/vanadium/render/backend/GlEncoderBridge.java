package com.vanadium.render.backend;

/**
 * Duck bridge mixed into {@code GlCommandEncoder} so {@link GlSharedFence} can poll or wait on a
 * submit index without allocating a new {@code GlFence} wrapper per buffer pool every frame.
 */
public interface GlEncoderBridge {
	boolean vanadium$awaitSubmit(long submitIndex, long timeoutNs);

	/** Only the Windows AMD encoder with native swap timing opts in. */
	default GlFrameWait vanadium$nativeFrameWait() { return null; }

	/**
	 * Arms swap-before-wait for the upcoming final {@code submit()} of {@code Minecraft.renderFrame}:
	 * the mandatory completion fence wait and {@code transientMemory.rotate()} are deferred together
	 * until {@link #vanadium$drainDeferredRetirement()} runs immediately after {@code glfwSwapBuffers}.
	 */
	default void vanadium$armDeferredRetirement() {}

	/** Finishes any deferred mandatory fence wait and {@code transientMemory.rotate()}. */
	default void vanadium$drainDeferredRetirement() {}

	/** Flushes deferred clears, FBO unbinds, and pass caches before an external present blit. */
	default void vanadium$flushBeforeExternalPresent() {}

	/** Returns the encoder's current (not-yet-submitted) submit index on the render thread. */
	default long vanadium$currentSubmitIndex() { return 0L; }

	/**
	 * Records that an external OpenGL fence inserted strictly AFTER submit {@code submitIndex}
	 * in the same FIFO context has already signaled, proving all submits {@code <= submitIndex}
	 * are GPU-complete so {@code awaitSubmit} can retire them without a duplicate wait syscall.
	 */
	default void vanadium$markSubmitCompletedThrough(long submitIndex) {}

	/** Optional zero-overhead GlDiag hook: records {@code GpuSurface.present()} duration when {@code -Dvanadium.diag.gl=true}. */
	default void vanadium$recordDiagSwap(long swapNs) {}
}
