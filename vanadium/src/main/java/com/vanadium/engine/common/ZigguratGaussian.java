package com.vanadium.engine.common;

import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.MarsagliaPolarGaussian;

/**
 * Normally distributed numbers from a 256-layer ziggurat (Marsaglia and Tsang 2000). About 99 in 100 calls cost
 * one random draw and one multiplication, where the polar method needs two or more draws, a logarithm, a
 * square root and a division.
 *
 * <p>The sequence differs from vanilla's for the same seed, so this is only for client effects. World
 * generation and the server keep vanilla's.
 */
public final class ZigguratGaussian extends MarsagliaPolarGaussian {
	private static final int LAYERS = 256;
	/** Where the tail begins, and the area of every layer, for 256 layers. */
	private static final double TAIL = 3.6541528853610088;
	private static final double AREA = 0.00492867323399;
	/** Right edge of each layer. Layer 0 is the base strip, widened so it also holds the tail's area. */
	private static final double[] EDGE = new double[LAYERS + 1];
	/** The density at each edge. */
	private static final double[] DENSITY = new double[LAYERS + 1];
	private static final double UNIT = 0x1.0p-23;

	static {
		EDGE[0] = AREA / density(TAIL);
		EDGE[1] = TAIL;
		DENSITY[1] = density(TAIL);
		for (int i = 2; i < LAYERS; i++) {
			DENSITY[i] = DENSITY[i - 1] + AREA / EDGE[i - 1];
			EDGE[i] = Math.sqrt(-2.0 * Math.log(DENSITY[i]));
		}
		EDGE[LAYERS] = 0.0;
		DENSITY[LAYERS] = 1.0;
	}

	public ZigguratGaussian(RandomSource random) {
		super(random);
	}

	private static double density(double x) {
		return Math.exp(-0.5 * x * x);
	}

	@Override
	public void reset() {}

	@Override
	public double nextGaussian() {
		while (true) {
			// Independent bits: 8 for the layer, 24 with the sign for the position.
			int bits = this.randomSource.nextInt();
			int layer = bits & (LAYERS - 1);
			double x = (bits >> 8) * UNIT * EDGE[layer];
			if (Math.abs(x) < EDGE[layer + 1]) return x;
			if (layer == 0) return tail(bits < 0);
			double y = DENSITY[layer] + (DENSITY[layer + 1] - DENSITY[layer]) * this.randomSource.nextDouble();
			if (y < density(x)) return x;
		}
	}

	private double tail(boolean negative) {
		double x;
		double y;
		do {
			// 1 - nextDouble() is never zero, so the logarithm is finite.
			x = -Math.log(1.0 - this.randomSource.nextDouble()) / TAIL;
			y = -Math.log(1.0 - this.randomSource.nextDouble());
		} while (y + y < x * x);
		return negative ? -TAIL - x : TAIL + x;
	}
}
