package com.vanadium.render.fastwrite;

import net.minecraft.core.Direction;

/** A quad of an item model, with its corners in one array. */
public interface ItemQuad {
	/** x, y, z, u, v of each corner. */
	float[] vanadium$corners();

	Direction vanadium$direction();

	/** Which tint colors it, -1 for none. */
	int vanadium$tint();

	/** The packed light including the quad's own glow. */
	int vanadium$light(int light);
}
