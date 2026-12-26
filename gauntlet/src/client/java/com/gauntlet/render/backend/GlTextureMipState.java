package com.gauntlet.render.backend;

public interface GlTextureMipState {
	boolean gauntlet$hasMipParameter(int parameter, int level, long generation);
	void gauntlet$recordMipParameter(int parameter, int level, long generation);
}
