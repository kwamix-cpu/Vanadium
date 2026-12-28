package com.vanadium.ui;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.tuning.ModSettings;
import com.vanadium.visuals.VisualsRuntime;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** The rows that set the other performance mods up. Every change is shown before it is made. */
final class ModSetup {
	private static final long SHOW_MS = 6000L;

	private final ModSettings settings;

	ModSetup(ModSettings settings) {
		this.settings = settings;
	}

	static void add(List<SettingRow> rows) {
		FabricLoader loader = FabricLoader.getInstance();
		new ModSetup(new ModSettings(loader.getConfigDir(), loader::isModLoaded)).addRows(rows);
	}

	void addRows(List<SettingRow> rows) {
		rows.add(new SettingRow.Header("vanadium.section.otherMods"));
		rows.add(new SettingRow.Action("modSetup", (row, host) -> {
			List<ModSettings.Change> changes = settings.changes();
			if (changes.isEmpty()) row.flash(Component.translatable("vanadium.modSetup.fits"), SHOW_MS);
			else review(host, changes);
		}));
		rows.add(new SettingRow.Action("modSetupUndo", (row, host) -> {
			try {
				row.flash(settings.canUndo() ? Component.translatable("vanadium.modSetup.undone", settings.undo())
					: Component.translatable("vanadium.modSetup.noUndo"), SHOW_MS);
			} catch (IOException e) {
				failed(row, e);
			}
		}));
	}

	private void review(SettingRow.Host host, List<ModSettings.Change> changes) {
		List<SettingRow> rows = new ArrayList<>();
		rows.add(new SettingRow.Header("vanadium.action.modSetup"));
		rows.add(new SettingRow.Note(Component.translatable("vanadium.modSetup.note")));
		for (ModSettings.Change change : changes) {
			ModSettings.Rule rule = change.rule();
			rows.add(new SettingRow.Note(Component.translatable("vanadium.modSetup.change", VisualsRuntime.modDisplayName(rule.mod()),
				readable(rule.key()), readable(change.from()), readable(rule.best()))));
		}
		rows.add(new SettingRow.Action("modSetupApply", (row, h) -> {
			try {
				row.flash(Component.translatable("vanadium.modSetup.applied", settings.apply(changes)), SHOW_MS);
			} catch (IOException e) {
				failed(row, e);
			}
		}));
		host.details(rows);
	}

	private static void failed(SettingRow.Action row, IOException e) {
		VanadiumCommon.LOGGER.warn("Could not change another mod's settings", e);
		row.flash(Component.translatable("vanadium.modSetup.failed"), SHOW_MS);
	}

	/** {@code enable_toast_optimizations} as "toast optimizations", {@code fastFboBlit.value} as "fast fbo blit". */
	static String readable(String name) {
		return name.replace("\"", "").replaceFirst("\\.value$", "").replaceFirst("^enable_", "")
			.replaceAll("([a-z])([A-Z])", "$1 $2").replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
	}
}
