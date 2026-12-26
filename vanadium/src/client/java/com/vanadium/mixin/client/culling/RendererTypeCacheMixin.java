package com.vanadium.mixin.client.culling;

import com.vanadium.render.culling.RendererTypeCache;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin({EntityType.class, BlockEntityType.class})
public abstract class RendererTypeCacheMixin implements RendererTypeCache {
    @Unique private Object vanadium$dispatcher;
    @Unique private Object vanadium$cachedRenderer;
    @Unique private long vanadium$generation;
    @Override public Object vanadium$renderer(Object dispatcher, long generation) {
        return vanadium$dispatcher == dispatcher && vanadium$generation == generation ? vanadium$cachedRenderer : null;
    }
    @Override public void vanadium$renderer(Object dispatcher, long generation, Object renderer) {
        vanadium$dispatcher = dispatcher; vanadium$generation = generation; vanadium$cachedRenderer = renderer;
    }
    @Override public void vanadium$clearRenderer() { vanadium$dispatcher = null; vanadium$cachedRenderer = null; }
}
