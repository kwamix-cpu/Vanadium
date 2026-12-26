package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import com.vanadium.engine.client.DebugEntryText;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.IdentityHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.debug.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DebugScreenOverlay.class)
abstract class DebugEntryMixin {
    @Shadow @Final private Minecraft minecraft;
    @Unique private final IdentityHashMap<DebugScreenEntry, DebugEntryText> vanadium$text = new IdentityHashMap<>();
    @Unique private long vanadium$refreshedAt;
    @Unique private long vanadium$version;
    @Unique private Level vanadium$level;
    @Unique private LevelChunk vanadium$clientChunk;
    @Unique private LevelChunk vanadium$serverChunk;
    @Unique private long vanadium$frameNow;
    @Unique private boolean vanadium$frameExpired;

    @Inject(method = {"reset", "clearChunkCache"}, at = @At("HEAD"))
    private void vanadium$clear(CallbackInfo ci) {
        vanadium$text.clear();
        vanadium$level = null;
        vanadium$clientChunk = null;
        vanadium$serverChunk = null;
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void vanadium$snapshotFrameClock(CallbackInfo ci) {
        if (!VanadiumCommon.config().engineDebugHudCache) {
            return;
        }
        long now = System.nanoTime();
        long version = minecraft.debugEntries.getCurrentlyEnabledVersion();
        vanadium$frameNow = now;
        vanadium$frameExpired = now - vanadium$refreshedAt >= 50_000_000L || vanadium$version != version;
        if (vanadium$frameExpired) {
            vanadium$text.clear();
            vanadium$refreshedAt = now;
            vanadium$version = version;
        }
    }

    @WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/debug/DebugScreenEntry;display(Lnet/minecraft/client/gui/components/debug/DebugScreenDisplayer;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/chunk/LevelChunk;)V"))
    private void vanadium$entry(DebugScreenEntry entry, DebugScreenDisplayer output, Level level, LevelChunk client, LevelChunk server, Operation<Void> original) {
        if (!VanadiumCommon.config().engineDebugHudCache) {
            original.call(entry, output, level, client, server);
            return;
        }
        if (level != vanadium$level || client != vanadium$clientChunk || server != vanadium$serverChunk) {
            vanadium$text.clear();
            vanadium$refreshedAt = vanadium$frameNow;
            vanadium$level = level;
            vanadium$clientChunk = client;
            vanadium$serverChunk = server;
        }
        DebugEntryText text = vanadium$text.get(entry);
        if (text == null) {
            text = new DebugEntryText();
            original.call(entry, text, level, client, server);
            vanadium$text.put(entry, text);
        }
        text.replay(output);
    }
}
