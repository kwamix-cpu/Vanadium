package com.vanadium.platform;

import com.vanadium.VanadiumCommon;
import com.mojang.blaze3d.platform.MacosUtil;
import net.minecraft.client.OptionInstance;

/** Later versions have an Exclusive Fullscreen option. Here Vanadium keeps it, on unless the player wants borderless. */
public final class FullscreenOption {
	private static OptionInstance<Boolean> exclusive;

	private FullscreenOption() {}

	public static OptionInstance<Boolean> exclusive() {
		if (exclusive == null) {
			exclusive = OptionInstance.createBoolean("vanadium.fullscreen.exclusive", true,
				on -> VanadiumCommon.config().borderlessFullscreen = !on);
			if (VanadiumCommon.config().borderlessFullscreen) exclusive.set(false);
		}
		return exclusive;
	}

	public static boolean wantsBorderless() {
		return !MacosUtil.IS_MACOS && VanadiumCommon.config().borderlessFullscreen;
	}
}
