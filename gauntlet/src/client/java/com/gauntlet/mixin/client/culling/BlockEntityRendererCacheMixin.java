package com.gauntlet.mixin.client.culling;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.culling.RenderStatePool;
import com.gauntlet.render.culling.RendererTypeCache;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.google.common.collect.ImmutableMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Map;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BlockEntityRenderDispatcher.class)
public abstract class BlockEntityRendererCacheMixin {
    @Shadow private Map<BlockEntityType<?>, BlockEntityRenderer<?, ?>> renderers;
    @Unique private long gauntlet$generation;
    // Missing keys never retain this dispatcher through a global BlockEntityType.
    @Unique private final ReferenceOpenHashSet<Object> gauntlet$missing = new ReferenceOpenHashSet<>();
    @Unique private Map<?, ?> gauntlet$missingMap;

    @WrapOperation(method = {
            "getRenderer(Lnet/minecraft/world/level/block/entity/BlockEntity;)Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;",
            "getRenderer(Lnet/minecraft/client/renderer/blockentity/state/BlockEntityRenderState;)Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;"
    }, at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object gauntlet$renderer(Map<?, ?> map, Object type, Operation<Object> original) {
        if (!GauntletCommon.config().blockEntityRendererDirectCache || !(type instanceof RendererTypeCache cache)) return original.call(map, type);
        Object renderer = cache.gauntlet$renderer(this, gauntlet$generation);
        if (renderer != null) return renderer;
        boolean immutable = map == renderers && map instanceof ImmutableMap<?, ?>;
        if (immutable) {
            if (map != gauntlet$missingMap) {
                gauntlet$missing.clear();
                gauntlet$missingMap = map;
            }
            if (gauntlet$missing.contains(type)) return null;
        }
        renderer = original.call(map, type);
        if (renderer != null) cache.gauntlet$renderer(this, gauntlet$generation, renderer);
        else if (immutable) gauntlet$missing.add(type);
        return renderer;
    }
    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void gauntlet$reloadHead(CallbackInfo ci) {
        gauntlet$missing.clear();
        gauntlet$missingMap = null;
        for (BlockEntityType<?> type : renderers.keySet()) ((RendererTypeCache) type).gauntlet$clearRenderer();
        gauntlet$generation++;
    }

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void gauntlet$reloadReturn(CallbackInfo ci) {
        gauntlet$generation++;
        RenderStatePool.clear();
    }
}
