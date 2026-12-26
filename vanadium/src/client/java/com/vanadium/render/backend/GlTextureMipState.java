package com.vanadium.render.backend;

public interface GlTextureMipState {
	boolean vanadium$hasMipParameter(int parameter, int level, long generation);
	void vanadium$recordMipParameter(int parameter, int level, long generation);
}
