package com.gauntlet.ui;

import com.gauntlet.core.tuning.PcProfile;
import com.gauntlet.render.pacing.GauntletPacerRuntime;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;

/** The PC this game runs on, for the automatic setups. */
final class SetupDevice {
	private SetupDevice() {}

	static PcProfile profile() {
		var device = RenderSystem.tryGetDevice();
		var info = device == null ? null : device.getDeviceInfo();
		return PcProfile.of(info == null ? null : info.name(), info == null ? null : info.vendorName(),
			Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory() >> 20, refreshRate());
	}

	static int refreshRate() {
		return GauntletPacerRuntime.detectedRefreshRate(Minecraft.getInstance());
	}
}
