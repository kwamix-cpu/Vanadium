package com.gauntlet.engine;

/**
 * On every shape: which faces support what. Bits 0-17 say which answers are known, bits 32-49 hold
 * them. One word, so a race between threads can only lose an answer and compute it again.
 */
public interface SupportCache {
	long gauntlet$supports();

	void gauntlet$setSupports(long supports);
}
