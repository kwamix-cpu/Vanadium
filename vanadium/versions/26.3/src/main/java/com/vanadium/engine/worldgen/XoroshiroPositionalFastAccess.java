package com.vanadium.engine.worldgen;

/**
 * Primitive seed access and a zero-allocation float draw for material rules.
 */
public interface XoroshiroPositionalFastAccess {
	float vanadium$nextFloatAt(int x, int y, int z);
	long vanadium$seedLo();
	long vanadium$seedHi();
}
