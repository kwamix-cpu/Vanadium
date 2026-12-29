package com.vanadium.ui;

import static com.vanadium.ui.VideoPalette.colors;

import com.vanadium.core.config.VanadiumConfig;
import com.vanadium.core.tuning.PcProfile;
import com.vanadium.core.tuning.SetupRules;
import com.vanadium.core.tuning.SetupRules.Goal;
import com.vanadium.visuals.SpeedTest;
import com.vanadium.visuals.VisualsDiagnostics;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Sets every page up for one goal on this PC. It works on the rows the pages show, so it only touches
 * settings this Minecraft version has and no other mod has taken over.
 */
final class SetupTool {
	private static final int MIN_GAMEPLAY_MS = 3000;
	private static final long KEEP_NS = 250_000_000L;

	private final VanadiumConfig config;
	private final Supplier<List<SettingRow>> pages;
	private final PcProfile pc;
	private final int wantedFps;
	/** Frames per second when the page was opened. 0 when unknown, or no longer true. */
	private int fps;
	private Map<String, Binding<?>> bindings;
	private Goal shownGoal;
	private Component shown;
	private long shownAt;

	SetupTool(VanadiumConfig config, Supplier<List<SettingRow>> pages, PcProfile pc, int fps, int wantedFps) {
		this.config = config;
		this.pages = pages;
		this.pc = pc;
		this.fps = fps;
		this.wantedFps = wantedFps;
	}

	/** Use a frozen sample of actual gameplay. Menu frames never influence a setup. */
	static void add(List<SettingRow> rows, VanadiumConfig config, Supplier<List<SettingRow>> pages) {
		Minecraft minecraft = Minecraft.getInstance();
		int hz = SetupDevice.refreshRate();
		int target = VisualsDiagnostics.targetFps(minecraft);
		var recent = VisualsDiagnostics.snapshot();
		int sampled = minecraft.level != null && recent.samples() * recent.meanMs() >= MIN_GAMEPLAY_MS
			? (int) Math.round(1000.0 / recent.meanMs()) : 0;
		new SetupTool(config, pages, SetupDevice.profile(), sampled,
			target > 0 && hz > 0 ? Math.min(target, hz) : Math.max(target, hz)).addRows(rows);
		ModSetup.add(rows);
	}

	void addRows(List<SettingRow> rows) {
		rows.add(new SettingRow.Header("vanadium.section.setup"));
		rows.add(new SettingRow.Stat("vanadium.stat.pc", () -> pc.graphics().isEmpty() ? text("vanadium.pc.unknown") : pc.graphics(), () -> colors.text)
			.hintWhen(() -> Component.translatable("vanadium.stat.pc.hint", pc.threads(), pc.heapMb(),
				Component.translatable("vanadium.pc." + pc.tier().name().toLowerCase(Locale.ROOT)))));
		rows.add(new SettingRow.Stat("vanadium.stat.setup", this::current, () -> colors.text));
		for (Goal goal : Goal.values()) {
			String id = "setup." + goal.name().toLowerCase(Locale.ROOT);
			rows.add(new SettingRow.Action(id, (row, host) -> {
				if (goal == Goal.REPAIR || plan(goal).lighter() > lighter(goal)) {
					review(host, goal);
				} else {
					applyAndNotify(row, host, goal, false);
				}
			}).describedBy(() -> describe(goal)).reviewWith(goal == Goal.REPAIR ? null : host -> review(host, goal)));
		}
		rows.add(new SettingRow.Action("speedTest", (row, host) -> {
			Component problem = SpeedTest.start();
			row.flash(problem == null ? Component.translatable("vanadium.speedTest.armed") : problem, 6000L);
		}));
		rows.add(new SettingRow.Note(Component.translatable("vanadium.note.shortcuts")));
		rows.add(SettingRow.Header.advanced("vanadium.section.review"));
		rows.add(new SettingRow.Note(Component.translatable("vanadium.note.setup")));
		for (Goal goal : Goal.values()) {
			if (goal == Goal.REPAIR) continue;
			rows.add(new SettingRow.Action("review." + goal.name().toLowerCase(Locale.ROOT), host -> review(host, goal)));
		}
	}

	/** The setup in place, or that the player has settings of their own. */
	private String current() {
		for (Goal goal : Goal.values()) {
			if (!goal.name().equals(config.setupGoal)) continue;
			var changes = SetupRules.plan(goal, pc, values(), config.setupLighter, false).changes();
			if (changes.isEmpty()) return text("vanadium.setup." + goal.name().toLowerCase(Locale.ROOT));
			long kept = changes.entrySet().stream().filter(e -> protectedOverride(e.getKey(), e.getValue())).count();
			if (kept != 0) return Component.translatable("vanadium.setup.customKept", kept).getString();
		}
		return text("vanadium.setup.custom");
	}

	SetupRules.Plan plan(Goal goal) {
		return SetupRules.plan(goal, pc, values(), lighter(goal),
			goal.name().equals(config.setupGoal) && SetupRules.tooSlow(fps, wantedFps));
	}

	private int lighter(Goal goal) {
		return goal.name().equals(config.setupGoal) ? config.setupLighter : 0;
	}

	/** One edit, so one Undo brings everything back. False when there was nothing to change. */
	boolean apply(Goal goal, SettingRow.Host host) {
		return apply(goal, host, false) > 0;
	}

	static boolean protectedOverride(String id, Object next) {
		return Boolean.TRUE.equals(next) && (id.startsWith("terrain") || id.startsWith("backend")
			|| id.equals("guiHudFrameCache"));
	}

	private int apply(Goal goal, SettingRow.Host host, boolean restore) {
		SetupRules.Plan plan = plan(goal);
		Map<String, Object> edits = new LinkedHashMap<>(plan.changes());
		if (!restore) edits.entrySet().removeIf(e -> protectedOverride(e.getKey(), e.getValue()));
		if (edits.isEmpty() && !plan.changes().isEmpty()) return 0;
		host.bulkEdit(() -> {
			edits.forEach((key, value) -> set(host, bindings.get(key), value));
			if (goal != Goal.REPAIR) {
				config.setupGoal = goal.name();
				config.setupLighter = plan.lighter();
			}
		});
		if (!edits.isEmpty()) fps = 0;
		shown = null;
		return edits.size();
	}

	private void applyAndNotify(SettingRow.Action row, SettingRow.Host host, Goal goal, boolean restore) {
		int planned = plan(goal).changes().size();
		int count = apply(goal, host, restore);
		row.flash(Component.translatable(planned > count ? "vanadium.setup.kept"
			: count > 0 ? "vanadium.setup.applied" : "vanadium.setup.fits", count, planned - count), 3500L);
	}

	private void review(SettingRow.Host host, Goal goal) {
		var rows = new java.util.ArrayList<SettingRow>();
		rows.add(new SettingRow.Header("vanadium.action.setup." + goal.name().toLowerCase(Locale.ROOT)));
		rows.add(new SettingRow.Note(summary(goal, false)));
		var plan = plan(goal);
		boolean overrides = false;
		// Keep the edit order intact. Only the review is sorted by impact.
		for (int rank = 0; rank < 4; rank++) {
			for (var change : plan.changes().entrySet()) {
				String key = change.getKey();
				Object value = change.getValue();
				boolean keep = protectedOverride(key, value);
				var gate = SettingRow.OptionRow.gateFor(key);
				int priority = keep ? 0 : gate != SettingRow.OptionRow.Gate.NONE ? 1
					: Boolean.TRUE.equals(value) || key.startsWith("drawDistance") ? 2 : 3;
				if (priority != rank) continue;
				overrides |= keep;
				var message = Component.literal("");
				if (keep) message.append(Component.translatable("vanadium.setup.protected")).append(" · ");
				if (gate != SettingRow.OptionRow.Gate.NONE) message.append(Component.translatable(
					gate == SettingRow.OptionRow.Gate.RESTART ? "vanadium.ui.gate.restart" : "vanadium.ui.gate.shader")).append(" · ");
				rows.add(new SettingRow.Note(message.append(line(bindings.get(key), value))));
			}
		}
		if (!plan.changes().isEmpty()) {
			if (plan.changes().entrySet().stream().anyMatch(e -> !protectedOverride(e.getKey(), e.getValue()))) {
				rows.add(new SettingRow.Action(overrides ? "applyPlan" : "applyAll", h -> {
					apply(goal, h, false);
					h.back();
				}));
			}
			if (overrides) rows.add(new SettingRow.Action("restorePlan", h -> {
				apply(goal, h, true);
				h.back();
			}));
		}
		host.details(rows);
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void set(SettingRow.Host host, Binding binding, Object value) {
		binding.set(value);
		host.changed(binding);
	}

	/** What the setup is for, then what it would change right now. */
	private Component describe(Goal goal) {
		long now = System.nanoTime();
		if (shown != null && shownGoal == goal && now - shownAt < KEEP_NS) return shown;
		shownGoal = goal;
		shown = summary(goal, true);
		shownAt = now;
		return shown;
	}

	private Component summary(Goal goal, boolean highlights) {
		SetupRules.Plan plan = plan(goal);
		Map<String, Object> changes = plan.changes();
		MutableComponent text = Component.translatable("vanadium.tooltip.setup." + goal.name().toLowerCase(Locale.ROOT)).append("\n\n");
		if (plan.lighter() > lighter(goal)) {
			text.append(Component.translatable("vanadium.setup.slow", fps, wantedFps)).append("\n");
		}
		if (changes.isEmpty()) {
			text.append(Component.translatable(goal != Goal.REPAIR && SetupRules.tooSlow(fps, wantedFps) ? "vanadium.setup.lightest" : "vanadium.setup.fits"));
		} else {
			long restart = changes.keySet().stream().filter(VanadiumSettingsScreen.RestartGate::requiresRestart).count();
			long minecraft = changes.keySet().stream().filter(key -> bindings.get(key).isVanilla()).count();
			text.append(Component.translatable("vanadium.setup.summary", minecraft, changes.size() - minecraft, restart));
			for (String key : List.of("extendedFpsLimit", "options.renderDistance", "options.simulationDistance",
					"options.renderClouds", "options.particles")) {
				if (highlights && changes.containsKey(key)) text.append("\n").append(line(bindings.get(key), changes.get(key)));
			}
		}
		return text;
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static Component line(Binding binding, Object value) {
		return Component.translatable("vanadium.setup.change", binding.label(), binding.format(binding.get()), binding.format(value));
	}

	private Map<String, Object> values() {
		if (bindings == null) {
			bindings = new LinkedHashMap<>();
			for (SettingRow row : pages.get()) {
				if (row instanceof SettingRow.OptionRow<?> option && option.settable()) bindings.putIfAbsent(key(option.binding), option.binding);
			}
		}
		Map<String, Object> values = new LinkedHashMap<>();
		bindings.forEach((key, binding) -> values.put(key, binding.get()));
		return values;
	}

	/** Minecraft's options by translation key, because their own name depends on the language. */
	private static String key(Binding<?> binding) {
		return binding.isVanilla() && binding.label().getContents() instanceof TranslatableContents caption ? caption.getKey() : binding.id();
	}

	private static String text(String key) {
		return Component.translatable(key).getString();
	}
}
