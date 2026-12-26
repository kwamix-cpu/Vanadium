package com.gauntlet.api;

import java.util.List;

/**
 * Live settings and engine-status bridge allowing companion UIs (such as Aurora
 * Client's Settings -> Performance page) to inspect and toggle Gauntlet options
 * without depending on Gauntlet internals.
 */
public interface GauntletSettingsBridge {
	List<GauntletOptionDescriptor> options();

	boolean getBoolean(String key);

	boolean setBoolean(String key, boolean value);

	void save();

	String statusSummary();

	boolean isVulkanMeshShaderActive();

	String mixinHealthSummary();
}
