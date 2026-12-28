package com.vanadium.core.tuning;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Settings of other performance mods that cost frames when they are off. Reads and edits those mods' own files in
 * the config folder, which they read when the game starts. Only a value the file already has is ever changed, and
 * the one it replaced is kept for {@link #undo}.
 */
public final class ModSettings {
	/** @param key the name in the file, with dots between the levels of a JSON file */
	public record Rule(String mod, String file, String key, String best) {}

	public record Change(Rule rule, String from) {}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final String UNDO_FILE = "vanadium-other-mods.json";
	private static final List<Rule> RULES = new ArrayList<>();

	static {
		rules("badoptimizations", "badoptimizations.txt", "true", "enable_lightmap_caching",
			"enable_debug_renderer_disable_if_not_needed", "enable_particle_manager_optimization", "enable_toast_optimizations",
			"enable_entity_renderer_caching", "enable_block_entity_renderer_caching", "enable_remove_redundant_fov_calculations",
			"enable_remove_tutorial_if_not_demo");
		rules("immediatelyfast", "immediatelyfast.json", "true", "enhanced_batching", "font_atlas_resizing", "map_atlas_generation",
			"skip_text_translucency_sorting", "fast_text_lookup", "avoid_redundant_framebuffer_switching", "batch_animated_item_updates",
			"fast_gui_layer_lookup");
		rules("gnetum", "gnetum.json", "ON", "enabled.value", "fastFboBlit.value");
		rules("particle_core", "particle_core_config.toml", "\"AGGRESSIVE\"", "cullingBehavior");
		rules("ixeris", "ixeris.toml", "true", "enabledOnWindows", "flexibleThreading");
		rules("ixeris", "ixeris.toml", "false", "fullyBlockingMode", "logPollingCalls", "logBlockingCalls", "logCacheIssues");
	}

	private final Path folder;
	private final Predicate<String> installed;

	public ModSettings(Path folder, Predicate<String> installed) {
		this.folder = folder;
		this.installed = installed;
	}

	private static void rules(String mod, String file, String best, String... keys) {
		for (String key : keys) RULES.add(new Rule(mod, file, key, best));
	}

	/** What would be changed now. */
	public List<Change> changes() {
		Map<String, String> files = new LinkedHashMap<>();
		List<Change> changes = new ArrayList<>();
		for (Rule rule : RULES) {
			if (!installed.test(rule.mod)) continue;
			String value = get(files.computeIfAbsent(rule.file, this::read), rule.file, rule.key);
			if (value != null && !value.equals(rule.best)) changes.add(new Change(rule, value));
		}
		return changes;
	}

	/** Returns how many settings were changed. */
	public int apply(List<Change> changes) throws IOException {
		JsonObject undo = undoValues();
		for (Change change : changes) {
			JsonObject file = undo.getAsJsonObject(change.rule.file);
			if (file == null) undo.add(change.rule.file, file = new JsonObject());
			// Keep the player's first value when a setting is changed twice.
			if (!file.has(change.rule.key)) file.addProperty(change.rule.key, change.from);
		}
		// First, so a value is never lost when a later write fails.
		write(UNDO_FILE, GSON.toJson(undo));
		int done = 0;
		for (Change change : changes) {
			if (set(change.rule.file, change.rule.key, change.from, change.rule.best)) done++;
		}
		return done;
	}

	public boolean canUndo() {
		return !undoValues().isEmpty();
	}

	/** Puts back what {@link #apply} replaced. A setting the player changed since then is left alone. */
	public int undo() throws IOException {
		JsonObject undo = undoValues();
		int done = 0;
		for (Rule rule : RULES) {
			JsonObject file = undo.getAsJsonObject(rule.file);
			if (file != null && file.has(rule.key) && set(rule.file, rule.key, rule.best, file.get(rule.key).getAsString())) done++;
		}
		Files.deleteIfExists(folder.resolve(UNDO_FILE));
		return done;
	}

	private JsonObject undoValues() {
		JsonObject saved = object(read(UNDO_FILE));
		return saved == null ? new JsonObject() : saved;
	}

	private boolean set(String file, String key, String from, String to) throws IOException {
		String text = read(file);
		if (!from.equals(get(text, file, key))) return false;
		if (file.endsWith(".json")) {
			JsonObject root = object(text);
			String[] path = key.split("\\.");
			JsonObject parent = parent(root, path);
			String name = path[path.length - 1];
			boolean flag = parent.getAsJsonPrimitive(name).isBoolean();
			parent.add(name, flag ? new JsonPrimitive(Boolean.parseBoolean(to)) : new JsonPrimitive(to));
			write(file, GSON.toJson(root));
		} else {
			Matcher line = line(text, key);
			if (!line.find()) return false;
			write(file, text.substring(0, line.start(1)) + to + text.substring(line.end(1)));
		}
		return true;
	}

	private static String get(String text, String file, String key) {
		if (file.endsWith(".json")) {
			JsonObject root = object(text);
			String[] path = key.split("\\.");
			JsonObject parent = root == null ? null : parent(root, path);
			JsonElement value = parent == null ? null : parent.get(path[path.length - 1]);
			return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
		}
		Matcher line = line(text, key);
		return line.find() ? line.group(1) : null;
	}

	/** One {@code key: value} or {@code key = value} line that is not a comment. */
	private static Matcher line(String text, String key) {
		return Pattern.compile("(?m)^[ \\t]*" + Pattern.quote(key) + "[ \\t]*[:=][ \\t]*([^\\s#]+)").matcher(text);
	}

	private static JsonObject parent(JsonObject root, String[] path) {
		JsonObject at = root;
		for (int i = 0; i < path.length - 1; i++) {
			if (!(at.get(path[i]) instanceof JsonObject next)) return null;
			at = next;
		}
		return at;
	}

	private static JsonObject object(String text) {
		try {
			return JsonParser.parseString(text) instanceof JsonObject object ? object : null;
		} catch (JsonParseException e) {
			return null;
		}
	}

	/** Empty when the file is missing or cannot be read. */
	private String read(String file) {
		try {
			return Files.readString(folder.resolve(file), StandardCharsets.UTF_8);
		} catch (IOException e) {
			return "";
		}
	}

	private void write(String file, String text) throws IOException {
		Path target = folder.resolve(file);
		Path temporary = folder.resolve(file + ".vanadium-tmp");
		Files.writeString(temporary, text, StandardCharsets.UTF_8);
		Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
	}
}
