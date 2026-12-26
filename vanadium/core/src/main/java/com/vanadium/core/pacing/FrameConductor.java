package com.vanadium.core.pacing;

/**
 * Trades detail for speed only while the game is too slow, and gives it back afterwards. Each stage
 * hides small and distant things a little sooner and spends less of every frame on new chunks.
 *
 * <p>A stage has to earn its place: if hiding more did not make frames faster, the slowdown lies
 * elsewhere, so the detail comes straight back and stays for a while. Going back a stage too early
 * doubles the wait before the next attempt, so the picture does not flicker between two stages.
 *
 * <p>Players and name tags are never affected.
 */
public final class FrameConductor {
	/** Distances in blocks. {@code uploadShare} scales the time spent per frame on new chunks. */
	public record Stage(int mobs, int details, int blockEntities, int signText, int particles, double uploadShare) {}

	private static final int FAR = Integer.MAX_VALUE;
	private static final Stage[] STAGES = {
		new Stage(FAR, FAR, FAR, FAR, FAR, 1.0),
		new Stage(64, 40, 64, 32, 48, 0.75),
		new Stage(48, 28, 48, 20, 32, 0.55),
		new Stage(32, 16, 32, 12, 16, 0.4),
	};
	public static final int LAST = STAGES.length - 1;

	private static final long WINDOW_NS = 500_000_000L;
	private static final int WINDOW_FRAMES = 8;
	/** Longer gaps are loading screens or pauses, not slow frames. */
	private static final long GAP_NS = 400_000_000L;
	/** A frame time this much over the target counts as late, so jitter around it does not. */
	private static final double LATE = 1.06;
	/** The least a stage has to shorten frames by to be kept. */
	private static final double WORTHWHILE = 0.97;
	private static final int LATE_WINDOWS = 2;
	private static final int PATIENCE = 8;
	private static final int MAX_PATIENCE = 128;
	/** Windows to leave things alone after a stage did not help. Doubles each time, up to the maximum. */
	private static final int FUTILE_WINDOWS = 40;
	private static final int MAX_FUTILE_WINDOWS = 320;
	/** A world that is still loading is slow for reasons that hiding things cannot fix. */
	private static final int LOADING_WINDOWS = 10;
	/** The first window after a change mixes both stages. */
	private static final int SETTLE_WINDOWS = 1;

	private int stage;
	private long lastFrame;
	private long windowNs;
	private int windowFrames;
	private int lateWindows;
	private int calmWindows;
	private int patience = PATIENCE;
	private int hold;
	private int futility = FUTILE_WINDOWS;
	private int settle = LOADING_WINDOWS;
	private int windowsSinceRelaxed = Integer.MAX_VALUE;
	/** Frame time before the last step up, or 0 once that step has been judged. */
	private double before;

	public int stage() {
		return this.stage;
	}

	public Stage limits() {
		return STAGES[this.stage];
	}

	/** Forget everything and show full detail. */
	public void reset() {
		this.stage = 0;
		this.patience = PATIENCE;
		this.hold = 0;
		this.windowsSinceRelaxed = Integer.MAX_VALUE;
		this.before = 0;
		this.futility = FUTILE_WINDOWS;
		this.settle = LOADING_WINDOWS;
		this.lateWindows = 0;
		this.calmWindows = 0;
		this.pause();
	}

	/** Keep the stage but do not count the time until the next frame. */
	public void pause() {
		this.lastFrame = 0;
		this.windowNs = 0;
		this.windowFrames = 0;
	}

	public void frame(long now, int targetFps) {
		long last = this.lastFrame;
		this.lastFrame = now;
		if (last == 0 || targetFps <= 0) {
			return;
		}
		long elapsed = now - last;
		if (elapsed <= 0 || elapsed > GAP_NS) {
			this.windowNs = 0;
			this.windowFrames = 0;
			return;
		}
		this.windowNs += elapsed;
		this.windowFrames++;
		if (this.windowNs >= WINDOW_NS && this.windowFrames >= WINDOW_FRAMES) {
			double mean = (double) this.windowNs / this.windowFrames;
			this.windowNs = 0;
			this.windowFrames = 0;
			this.window(mean, mean > LATE * 1.0e9 / targetFps);
		}
	}

	private void window(double mean, boolean late) {
		if (this.hold > 0) {
			this.hold--;
		}
		if (this.windowsSinceRelaxed != Integer.MAX_VALUE) {
			this.windowsSinceRelaxed++;
		}
		if (this.settle > 0) {
			this.settle--;
			return;
		}
		if (this.before != 0) {
			boolean helped = !late || mean <= this.before * WORTHWHILE;
			this.before = 0;
			if (!helped) {
				this.step(-1);
				this.hold = this.futility;
				this.futility = Math.min(MAX_FUTILE_WINDOWS, this.futility * 2);
				return;
			}
			this.futility = FUTILE_WINDOWS;
		}
		if (!late) {
			this.lateWindows = 0;
			if (this.stage > 0 && ++this.calmWindows >= this.patience) {
				this.step(-1);
				this.windowsSinceRelaxed = 0;
			}
			return;
		}
		this.calmWindows = 0;
		if (this.stage < LAST && this.hold == 0 && ++this.lateWindows >= LATE_WINDOWS) {
			this.patience = this.windowsSinceRelaxed <= PATIENCE ? Math.min(MAX_PATIENCE, this.patience * 2) : PATIENCE;
			this.windowsSinceRelaxed = Integer.MAX_VALUE;
			this.before = mean;
			this.step(1);
		}
	}

	private void step(int change) {
		this.stage += change;
		this.lateWindows = 0;
		this.calmWindows = 0;
		this.settle = SETTLE_WINDOWS;
	}
}
