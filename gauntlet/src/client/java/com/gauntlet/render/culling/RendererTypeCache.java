package com.gauntlet.render.culling;

/** Implemented by the direct fields added to EntityType and BlockEntityType. */
public interface RendererTypeCache {
    Object gauntlet$renderer(Object dispatcher, long generation);
    void gauntlet$renderer(Object dispatcher, long generation, Object renderer);
    void gauntlet$clearRenderer();
}
