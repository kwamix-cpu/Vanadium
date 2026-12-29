package com.vanadium.render.backend;

import com.mojang.blaze3d.systems.ScissorState;

/** A private render pass loan owned by one GL command encoder. */
public interface GlPassReuse {
	boolean ENABLED = Boolean.parseBoolean(System.getProperty("vanadium.gl.passPool", "true"));

	void vanadium$begin(int colors, ScissorState scissor);
	void vanadium$clear();
}
