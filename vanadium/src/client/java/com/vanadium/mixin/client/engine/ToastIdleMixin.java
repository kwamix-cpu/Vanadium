package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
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
    @Unique private boolean vanadium$hasMusicToast;

    @WrapOperation(method = {"initializeMusicToast", "setMusicToastDisplayState"}, at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lnet/minecraft/client/gui/components/toasts/ToastManager;nowPlayingToast:Lnet/minecraft/client/gui/components/toasts/ToastManager$ToastInstance;"))
    private void vanadium$trackMusicToast(ToastManager manager, @Coerce Object toast, Operation<Void> original) {
        original.call(manager, toast);
        vanadium$hasMusicToast = toast != null;
    }

    @Inject(method = {"update", "extractRenderState"}, at = @At("HEAD"), cancellable = true)
    private void vanadium$skipEmpty(CallbackInfo ci) {
        if (VanadiumCommon.config().engineIdleShortCircuits && !vanadium$hasMusicToast && visibleToasts.isEmpty()
                && queued.isEmpty() && playedToastSounds.isEmpty()) ci.cancel();
    }
}
