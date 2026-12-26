package com.gauntlet;

import com.gauntlet.core.config.ConfigStore;
import com.gauntlet.core.config.GauntletConfig;
import com.gauntlet.engine.common.EntityClassIndex;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

public final class GauntletCommon implements ModInitializer {
	public static final String MOD_ID = "gauntlet";
	public static final Logger LOGGER = LoggerFactory.getLogger("Gauntlet");

	private static volatile GauntletConfig config;
	private static volatile ConfigStore configStore;

	public static GauntletConfig config() {
		GauntletConfig current = config;
		if (current == null) {
			synchronized (GauntletCommon.class) {
				if (config == null) {
					Path path = FabricLoader.getInstance().getConfigDir().resolve("gauntlet.json");
					configStore = new ConfigStore(path);
					config = configStore.load();
				}
				current = config;
			}
		}
		return current;
	}

	public static void saveConfig() {
		ConfigStore store = configStore;
		GauntletConfig current = config;
		if (store != null && current != null) {
			store.save(current);
		}
	}

	@Override
	public void onInitialize() {
		config();
		// Warm the collision fast-path class indexes off the ticking thread when the fast paths
		// are enabled; blocks registered later by other mods fall back to lazy population on
		// first use.
		if (config().engineFastCollisions) {
			EntityClassIndex.prepopulate();
		}
		String mc = FabricLoader.getInstance().getModContainer("minecraft")
			.map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
		LOGGER.info("Gauntlet common engine initialized (mc {})", mc);
	}
}
