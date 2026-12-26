package com.gauntlet.platform;

/** Implemented on {@code Window} by the per-version borderless mixins. */
public interface BorderlessFlipWindow {
	/** Re-applies borderless fullscreen after Borderless Flip Optimization changes. */
	void gauntlet$reapplyBorderlessFlip();

	/** Returns true when this window is currently in borderless fullscreen mode. */
	boolean gauntlet$isBorderlessFullscreen();

	/** Returns true when this window is currently in exclusive fullscreen mode. */
	boolean gauntlet$isExclusiveFullscreen();
}
