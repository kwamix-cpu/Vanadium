package com.vanadium.render.gui;

/** One draw call of the HUD. */
public interface HudDraw {
	/** Whether its vertices and textures still exist. */
	boolean vanadium$usable();
}
