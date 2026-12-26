package com.vanadium.render.fastwrite;

import net.minecraft.client.model.geom.ModelPart;

/** Exposes precompiled cuboid metadata from {@link ModelPart.Cube} for part-level batched emission. */
public interface CompiledCubeAccess {
	CompiledCuboid vanadium$compiledCuboid();
	ModelPart.Polygon[] vanadium$polygons();
}
