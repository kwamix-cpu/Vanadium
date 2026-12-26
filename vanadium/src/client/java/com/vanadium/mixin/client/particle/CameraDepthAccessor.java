package com.vanadium.mixin.client.particle;

import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Camera.class)
public interface CameraDepthAccessor {
    @Accessor("depthFar") float vanadium$depthFar();
}
