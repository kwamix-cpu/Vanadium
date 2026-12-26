package com.vanadium.render.terrain;

import net.minecraft.client.renderer.chunk.VisGraph;

public interface ReusableVisGraph {
	ThreadLocal<VisGraph> IDLE = new ThreadLocal<>();
	void vanadium$resetGraph();
}
