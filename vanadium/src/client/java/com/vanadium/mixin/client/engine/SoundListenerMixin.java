package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import net.minecraft.client.Camera;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SoundEngine.class)
abstract class SoundListenerMixin {
    @Unique private Vec3 vanadium$position;
    @Unique private final Vector3f vanadium$forward = new Vector3f();
    @Unique private final Vector3f vanadium$up = new Vector3f();

    @Inject(method = "updateSource", at = @At(value = "NEW", target = "com/mojang/blaze3d/audio/ListenerTransform"), cancellable = true)
    private void vanadium$checkTransform(Camera camera, CallbackInfo ci) {
        if (!VanadiumCommon.config().engineSoundListenerThrottle) {
            vanadium$position = null;
            return;
        }
        var position = camera.position();
        var forward = camera.forwardVector();
        var up = camera.upVector();
        if (position.equals(vanadium$position)
                && vanadium$forward.equals(forward.x(), forward.y(), forward.z())
                && vanadium$up.equals(up.x(), up.y(), up.z())) {
            ci.cancel();
            return;
        }
        vanadium$position = position;
        vanadium$forward.set(forward);
        vanadium$up.set(up);
    }

    @Inject(method = {"loadLibrary", "stopAll", "destroy"}, at = @At("HEAD"))
    private void vanadium$resetTransform(CallbackInfo ci) {
        vanadium$position = null;
    }
}
