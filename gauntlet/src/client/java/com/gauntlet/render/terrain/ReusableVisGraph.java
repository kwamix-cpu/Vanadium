package com.gauntlet.render.terrain;

import net.minecraft.client.renderer.chunk.VisGraph;

public interface ReusableVisGraph {
	ThreadLocal<VisGraph> IDLE = new ThreadLocal<>();
	void gauntlet$resetGraph();
}
