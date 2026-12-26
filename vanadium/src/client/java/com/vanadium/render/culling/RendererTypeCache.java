package com.vanadium.render.culling;

/** Implemented by the direct fields added to EntityType and BlockEntityType. */
public interface RendererTypeCache {
    Object vanadium$renderer(Object dispatcher, long generation);
    void vanadium$renderer(Object dispatcher, long generation, Object renderer);
    void vanadium$clearRenderer();
}
