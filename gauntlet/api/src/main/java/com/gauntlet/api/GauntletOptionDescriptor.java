package com.gauntlet.api;

/**
 * Metadata and live value for one toggleable Gauntlet engine option exposed to
 * companion UIs such as Aurora Client's Settings screen.
 */
public record GauntletOptionDescriptor(
	String key,
	String label,
	String description,
	String category,
	boolean value,
	boolean requiresRestart
) {}
