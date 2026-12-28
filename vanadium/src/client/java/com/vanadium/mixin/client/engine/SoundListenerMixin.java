package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import net.minecraft.client.Camera;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SoundEngine.class)
abstract class SoundListenerMixin {
    /** 250 Hz cap (4 ms) for small continuous camera turns; large jumps and snap turns bypass immediately. */
    @Unique private static final long VANADIUM$MIN_UPDATE_NS = 4_000_000L;
    @Unique private static final double VANADIUM$TELEPORT_DIST_SQ = 1.0;
    @Unique private static final float VANADIUM$SNAP_TURN_COS = 0.85f;

    @Unique private Vec3 vanadium$position;
    @Unique private final Vector3f vanadium$forward = new Vector3f();
    @Unique private final Vector3f vanadium$up = new Vector3f();
    @Unique private long vanadium$lastUpdateNs;
    @Unique private long vanadium$updateStartNs;

    @Inject(method = "updateSource", at = @At(value = "NEW", target = "com/mojang/blaze3d/audio/ListenerTransform"), cancellable = true)
    private void vanadium$checkTransform(Camera camera, CallbackInfo ci) {
        if (!VanadiumCommon.config().engineSoundListenerThrottle) {
            vanadium$position = null;
            vanadium$lastUpdateNs = 0L;
            vanadium$updateStartNs = FrameStallDiagnostics.isEnabled() ? System.nanoTime() : 0L;
            return;
        }
        var position = camera.position();
        var forward = camera.forwardVector();
        var up = camera.upVector();
        if (position.equals(vanadium$position)
                && vanadium$forward.equals(forward.x(), forward.y(), forward.z())
                && vanadium$up.equals(up.x(), up.y(), up.z())) {
            vanadium$updateStartNs = 0L;
            ci.cancel();
            return;
        }
        long nowNs = System.nanoTime();
        if (vanadium$position != null
                && (nowNs - vanadium$lastUpdateNs) < VANADIUM$MIN_UPDATE_NS
                && position.distanceToSqr(vanadium$position) < VANADIUM$TELEPORT_DIST_SQ
                && (vanadium$forward.x * forward.x() + vanadium$forward.y * forward.y() + vanadium$forward.z * forward.z()) >= VANADIUM$SNAP_TURN_COS
                && (vanadium$up.x * up.x() + vanadium$up.y * up.y() + vanadium$up.z * up.z()) >= VANADIUM$SNAP_TURN_COS) {
            vanadium$updateStartNs = 0L;
            ci.cancel();
            return;
        }
        vanadium$position = position;
        vanadium$forward.set(forward);
        vanadium$up.set(up);
        vanadium$lastUpdateNs = nowNs;
        vanadium$updateStartNs = FrameStallDiagnostics.isEnabled() ? nowNs : 0L;
    }

    @Inject(method = "updateSource", at = @At("RETURN"))
    private void vanadium$endUpdateSource(Camera camera, CallbackInfo ci) {
        long start = vanadium$updateStartNs;
        if (start != 0L) {
            vanadium$updateStartNs = 0L;
            FrameStallDiagnostics.addSoundNs(System.nanoTime() - start);
        }
    }

    @Inject(method = {"loadLibrary", "stopAll", "destroy"}, at = @At("HEAD"))
    private void vanadium$resetTransform(CallbackInfo ci) {
        vanadium$position = null;
        vanadium$lastUpdateNs = 0L;
        vanadium$updateStartNs = 0L;
    }
}
