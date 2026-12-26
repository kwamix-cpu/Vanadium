package com.gauntlet.engine.worldgen;

/**
 * Zero-allocation primitive Xoroshiro128++ access on {@code XoroshiroPositionalRandomFactory} for
 * {@code VerticalGradientCondition} and {@code OreVeinifier}.
 */
public interface XoroshiroPositionalFastAccess {
	float gauntlet$nextFloatAt(int x, int y, int z);
	long gauntlet$seedLo();
	long gauntlet$seedHi();
}
