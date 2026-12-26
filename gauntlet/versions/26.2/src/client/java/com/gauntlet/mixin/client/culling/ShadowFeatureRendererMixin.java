package com.gauntlet.mixin.client.culling;

import com.gauntlet.render.culling.FastShadowCache;
import com.gauntlet.render.fastwrite.FastShadowWriter;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.feature.ShadowFeatureRenderer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ShadowFeatureRenderer.class)
public abstract class ShadowFeatureRendererMixin {
    @Inject(method = "prepare", at = @At("HEAD"), cancellable = true)
    private void gauntlet$fastShadow(ShadowFeatureRenderer.Submit submit, VertexConsumer consumer, CallbackInfo ci) {
        if (FastShadowWriter.write(submit, consumer)) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "prepare", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/shapes/VoxelShape;bounds()Lnet/minecraft/world/phys/AABB;"))
    private AABB gauntlet$bounds(VoxelShape shape, Operation<AABB> original) {
        AABB cached = FastShadowCache.cachedFullCubeBounds(shape);
        return cached != null ? cached : original.call(shape);
    }
}
