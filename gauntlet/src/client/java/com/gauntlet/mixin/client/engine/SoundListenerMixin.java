package com.gauntlet.mixin.client.engine;

import com.gauntlet.GauntletCommon;
import net.minecraft.client.Camera;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SoundEngine.class)
abstract class SoundListenerMixin {
    @Unique private Vec3 gauntlet$position;
    @Unique private final Vector3f gauntlet$forward = new Vector3f();
    @Unique private final Vector3f gauntlet$up = new Vector3f();

    @Inject(method = "updateSource", at = @At(value = "NEW", target = "com/mojang/blaze3d/audio/ListenerTransform"), cancellable = true)
    private void gauntlet$checkTransform(Camera camera, CallbackInfo ci) {
        if (!GauntletCommon.config().engineSoundListenerThrottle) {
            gauntlet$position = null;
            return;
        }
        var position = camera.position();
        var forward = camera.forwardVector();
        var up = camera.upVector();
        if (position.equals(gauntlet$position)
                && gauntlet$forward.equals(forward.x(), forward.y(), forward.z())
                && gauntlet$up.equals(up.x(), up.y(), up.z())) {
            ci.cancel();
            return;
        }
        gauntlet$position = position;
        gauntlet$forward.set(forward);
        gauntlet$up.set(up);
    }

    @Inject(method = {"loadLibrary", "stopAll", "destroy"}, at = @At("HEAD"))
    private void gauntlet$resetTransform(CallbackInfo ci) {
        gauntlet$position = null;
    }
}
