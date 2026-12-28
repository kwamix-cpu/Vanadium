package com.vanadium.mixin;

import com.vanadium.core.config.VanadiumConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;

final class StartupMixinCompatibilityTest {
	@Test
	void savedParallelStartupCannotLaunchClassLoadingWorkers() {
		var plugin = new VanadiumClientMixinPlugin();
		var cfg = new VanadiumConfig();
		cfg.loadingParallelStartup = true;
		assertFalse(plugin.isConfigEnabled("StartupBeginMixin", cfg));
		assertFalse(plugin.isConfigEnabled("CrashReportPreloadMixin", cfg));
	}
}
