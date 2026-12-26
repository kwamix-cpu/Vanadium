package com.vanadium.core.tuning;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Finds which switches cost frames on this PC. Each one is turned off and on in short turns while the game
 * runs. One that seems to cost frames is tried again for longer, and what is found is compared as a whole
 * at the end, so a lucky moment does not decide.
 */
public final class SpeedTrial {
	static final long SETTLE_NS = 100_000_000L;
	static final long MEASURE_NS = 400_000_000L;
	private static final int MIN_FRAMES = 20;
	private static final int SCREEN_PAIRS = 2;
	private static final int CONFIRM_PAIRS = 6;
	private static final int FINAL_PAIRS = 8;
	/** Below this the difference is not worth a feature. */
	private static final double WORTH = 0.01;

	public enum Stage { SCREEN, CONFIRM, FINAL }

	/** {@code gain} is how much higher the frame rate is with {@code keys} off: 0.05 is 5%. */
	public record Result(Stage stage, List<String> keys, double onNs, double offNs, int wins, int pairs) {
		public double gain() {
			return onNs / offNs - 1;
		}

		boolean passes() {
			return gain() >= WORTH && wins * 4 >= pairs * 3;
		}
	}

	private final BiConsumer<String, Boolean> switcher;
	private final Deque<String> waiting;
	private final int total;
	private final List<Result> results = new ArrayList<>();
	private final List<String> found = new ArrayList<>();
	private long[] frames = new long[4096];
	private int frameCount;
	private Stage stage = Stage.SCREEN;
	private List<String> trying = List.of();
	private double[] windows = new double[0];
	private int window;
	private boolean on = true;
	private long windowStart;
	private long lastFrame;
	private int steps;
	private boolean done;

	/** All {@code keys} must be on. {@code switcher} turns one of them on or off. */
	public SpeedTrial(List<String> keys, BiConsumer<String, Boolean> switcher) {
		this.switcher = switcher;
		waiting = new ArrayDeque<>(keys);
		total = keys.size();
	}

	/** Once per frame. False when finished: what costs frames is then off, everything else on. */
	public boolean frame(long now) {
		if (done) return false;
		if (trying.isEmpty() && !next(now)) return false;
		long took = now - lastFrame;
		lastFrame = now;
		if (now - windowStart < SETTLE_NS) return true;
		if (frameCount == frames.length) frames = Arrays.copyOf(frames, frameCount * 2);
		frames[frameCount++] = took;
		if (now - windowStart < SETTLE_NS + MEASURE_NS || frameCount < MIN_FRAMES) return true;
		windows[window++] = typical();
		if (window == windows.length) {
			finishComparison();
			return next(now);
		}
		turn(isOn(window));
		startWindow(now);
		return true;
	}

	/** Turns everything back on. */
	public void cancel() {
		if (done) return;
		done = true;
		turn(true);
		// The last comparison has just turned these back on itself.
		if (stage != Stage.FINAL) found.forEach(key -> switcher.accept(key, true));
		found.clear();
	}

	public List<String> found() {
		return List.copyOf(found);
	}

	public List<Result> results() {
		return List.copyOf(results);
	}

	/** 0 to 1. The confirming part has an unknown length, so it only gets the last quarter. */
	public double progress() {
		if (done || total == 0) return 1;
		return stage == Stage.SCREEN ? 0.75 * Math.max(0, steps - 1) / total : stage == Stage.CONFIRM ? 0.8 : 0.95;
	}

	/** On, off, off, on: a PC that slowly gets faster or slower does not favor either. */
	private static boolean isOn(int window) {
		return window % 4 == 0 || window % 4 == 3;
	}

	private boolean next(long now) {
		if (waiting.isEmpty() && stage == Stage.SCREEN) {
			stage = Stage.CONFIRM;
			results.stream().filter(r -> r.gain() >= WORTH).sorted(Comparator.comparingDouble(Result::gain).reversed())
				.forEach(r -> waiting.addAll(r.keys()));
		}
		if (waiting.isEmpty() && stage == Stage.CONFIRM && !found.isEmpty()) {
			stage = Stage.FINAL;
			begin(List.copyOf(found), FINAL_PAIRS, now);
			return true;
		}
		if (waiting.isEmpty()) {
			done = true;
			return false;
		}
		begin(List.of(waiting.remove()), stage == Stage.SCREEN ? SCREEN_PAIRS : CONFIRM_PAIRS, now);
		return true;
	}

	private void begin(List<String> keys, int pairs, long now) {
		steps++;
		trying = keys;
		windows = new double[pairs * 2];
		window = 0;
		if (stage == Stage.FINAL) on = false;
		turn(true);
		startWindow(now);
	}

	private void startWindow(long now) {
		windowStart = now;
		lastFrame = now;
		frameCount = 0;
	}

	private void turn(boolean on) {
		if (this.on == on) return;
		this.on = on;
		trying.forEach(key -> switcher.accept(key, on));
	}

	private void finishComparison() {
		int pairs = windows.length / 2;
		double[] with = new double[pairs];
		double[] without = new double[pairs];
		int wins = 0;
		for (int i = 0; i < pairs; i++) {
			boolean onFirst = isOn(i * 2);
			with[i] = windows[i * 2 + (onFirst ? 0 : 1)];
			without[i] = windows[i * 2 + (onFirst ? 1 : 0)];
			if (without[i] < with[i]) wins++;
		}
		Result result = new Result(stage, trying, median(with), median(without), wins, pairs);
		results.add(result);
		boolean keepOff = stage != Stage.SCREEN && result.passes();
		turn(!keepOff);
		if (stage == Stage.CONFIRM && keepOff) found.addAll(trying);
		if (stage == Stage.FINAL && !keepOff) found.clear();
		on = true;
		trying = List.of();
	}

	/** The mean without the slowest tenth: those are memory cleanups and game ticks. */
	private double typical() {
		Arrays.sort(frames, 0, frameCount);
		int kept = Math.max(1, frameCount * 9 / 10);
		long sum = 0;
		for (int i = 0; i < kept; i++) sum += frames[i];
		return (double) sum / kept;
	}

	private static double median(double[] values) {
		double[] sorted = values.clone();
		Arrays.sort(sorted);
		int half = sorted.length / 2;
		return sorted.length % 2 == 1 ? sorted[half] : (sorted[half - 1] + sorted[half]) / 2;
	}
}
