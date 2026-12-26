package com.vanadium.engine.worldgen;

/**
 * Zero-allocation primitive Xoroshiro128++ access on {@code XoroshiroPositionalRandomFactory} for
 * {@code VerticalGradientCondition} and {@code OreVeinifier}.
 */
public interface XoroshiroPositionalFastAccess {
	float vanadium$nextFloatAt(int x, int y, int z);
	long vanadium$seedLo();
	long vanadium$seedHi();
}
