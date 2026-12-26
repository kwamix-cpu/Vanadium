package com.vanadium.api;

/**
 * Metadata and live value for one toggleable Vanadium engine option exposed to
 * companion UIs such as Aurora Client's Settings screen.
 */
public record VanadiumOptionDescriptor(
	String key,
	String label,
	String description,
	String category,
	boolean value,
	boolean requiresRestart
) {}
