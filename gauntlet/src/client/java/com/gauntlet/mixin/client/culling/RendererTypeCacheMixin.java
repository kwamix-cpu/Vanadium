package com.gauntlet.mixin.client.culling;

import com.gauntlet.render.culling.RendererTypeCache;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin({EntityType.class, BlockEntityType.class})
public abstract class RendererTypeCacheMixin implements RendererTypeCache {
    @Unique private Object gauntlet$dispatcher;
    @Unique private Object gauntlet$cachedRenderer;
    @Unique private long gauntlet$generation;
    @Override public Object gauntlet$renderer(Object dispatcher, long generation) {
        return gauntlet$dispatcher == dispatcher && gauntlet$generation == generation ? gauntlet$cachedRenderer : null;
    }
    @Override public void gauntlet$renderer(Object dispatcher, long generation, Object renderer) {
        gauntlet$dispatcher = dispatcher; gauntlet$generation = generation; gauntlet$cachedRenderer = renderer;
    }
    @Override public void gauntlet$clearRenderer() { gauntlet$dispatcher = null; gauntlet$cachedRenderer = null; }
}
