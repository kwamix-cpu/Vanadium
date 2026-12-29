package com.vanadium.ui;

import com.vanadium.VanadiumClient;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Fabric Loader alone doesn't register mod assets, so the labels also come from the jar itself. */
final class VideoResources {
	private static final Map<String, String> ENGLISH = loadEnglish();

	private static Map<String, String> loadEnglish() {
		var labels = new HashMap<String, String>();
		try (var stream = VideoResources.class.getResourceAsStream("/assets/vanadium/lang/en_us.json")) {
			if (stream != null) Language.loadFromJson(stream, labels::put);
		} catch (IOException e) {
			VanadiumClient.LOGGER.warn("Could not load settings labels", e);
		}
		return labels;
	}

	static MutableComponent tr(String key, Object... args) {
		return Component.translatableWithFallback(key, ENGLISH.get(key), args);
	}

	static boolean has(String key) {
		return Language.getInstance().has(key) || ENGLISH.containsKey(key);
	}
}
