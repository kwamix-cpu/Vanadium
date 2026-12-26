package com.gauntlet.mixin.client.engine;

import com.gauntlet.GauntletCommon;
import com.llamalad7.mixinextras.injector.wrapoperation.*;
import java.util.*;
import net.minecraft.client.gui.components.toasts.ToastManager;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ToastManager.class)
abstract class ToastIdleMixin {
    @Shadow @Final private List<?> visibleToasts;
    @Shadow @Final private Deque<?> queued;
    @Shadow @Final private Set<?> playedToastSounds;
    @Unique private boolean gauntlet$hasMusicToast;

    @WrapOperation(method = {"initializeMusicToast", "setMusicToastDisplayState"}, at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lnet/minecraft/client/gui/components/toasts/ToastManager;nowPlayingToast:Lnet/minecraft/client/gui/components/toasts/ToastManager$ToastInstance;"))
    private void gauntlet$trackMusicToast(ToastManager manager, @Coerce Object toast, Operation<Void> original) {
        original.call(manager, toast);
        gauntlet$hasMusicToast = toast != null;
    }

    @Inject(method = {"update", "extractRenderState"}, at = @At("HEAD"), cancellable = true)
    private void gauntlet$skipEmpty(CallbackInfo ci) {
        if (GauntletCommon.config().engineIdleShortCircuits && !gauntlet$hasMusicToast && visibleToasts.isEmpty()
                && queued.isEmpty() && playedToastSounds.isEmpty()) ci.cancel();
    }
}
