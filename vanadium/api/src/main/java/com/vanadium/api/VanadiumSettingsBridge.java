package com.vanadium.api;

import java.util.List;

/**
 * Live settings and engine-status bridge allowing companion UIs (such as Aurora
 * Client's Settings -> Performance page) to inspect and toggle Vanadium options
 * without depending on Vanadium internals.
 */
public interface VanadiumSettingsBridge {
	List<VanadiumOptionDescriptor> options();

	boolean getBoolean(String key);

	boolean setBoolean(String key, boolean value);

	void save();

	String statusSummary();

	boolean isVulkanMeshShaderActive();

	String mixinHealthSummary();
}
