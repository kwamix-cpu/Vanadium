package com.vanadium.platform;

/** Implemented on {@code Window} by the per-version borderless mixins. */
public interface BorderlessFlipWindow {
	/** Re-applies borderless fullscreen after Borderless Flip Optimization changes. */
	void vanadium$reapplyBorderlessFlip();

	/** Returns true when this window is currently in borderless fullscreen mode. */
	boolean vanadium$isBorderlessFullscreen();

	/** Returns true when this window is currently in exclusive fullscreen mode. */
	boolean vanadium$isExclusiveFullscreen();
}
