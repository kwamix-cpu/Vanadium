package com.vanadium.render.pacing;

import com.vanadium.core.pacing.FrameRateLimitPolicy;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;

/**
 * The Max Framerate value that the running game treats as Unlimited. Vanilla uses 260, but Polydium
 * raises it to 1500 and enforces everything below, so saving 260 there caps the game at 260 FPS.
 * The last stop of the game's own slider is that value, whichever mod changed it.
 */
public final class NativeFrameLimit {
	private static Options readFrom;
	private static int cutoff = FrameRateLimitPolicy.VANILLA_UNLIMITED_CUTOFF;

	private NativeFrameLimit() {}

	public static int cutoff(Options options) {
		if (options != readFrom) {
			cutoff = lastStop(options.framerateLimit().values());
			readFrom = options;
		}
		return cutoff;
	}

	static int lastStop(OptionInstance.ValueSet<Integer> values) {
		int last = values instanceof OptionInstance.SliderableValueSet<Integer> slider ? slider.fromSliderValue(1.0) : 0;
		return Math.max(last, FrameRateLimitPolicy.VANILLA_UNLIMITED_CUTOFF);
	}
}
