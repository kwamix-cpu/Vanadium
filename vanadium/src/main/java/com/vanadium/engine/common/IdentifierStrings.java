package com.vanadium.engine.common;

/**
 * Shares the strings inside identifiers. Equal identifiers then usually hold the same objects, which
 * {@code String.equals} accepts without comparing characters, and duplicates can be collected.
 *
 * <p>A fixed table that forgets on collision: no locks, and it cannot grow. Racing threads can only miss.
 */
public final class IdentifierStrings {
	private static final int SIZE = 1 << 13;
	private static final String[] TABLE = new String[SIZE];

	private IdentifierStrings() {}

	public static String share(String value) {
		int hash = value.hashCode();
		int slot = (hash ^ hash >>> 13) & (SIZE - 1);
		String known = TABLE[slot];
		if (value.equals(known)) return known;
		TABLE[slot] = value;
		return value;
	}
}
