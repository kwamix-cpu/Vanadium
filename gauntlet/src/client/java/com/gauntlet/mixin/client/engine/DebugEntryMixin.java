package com.gauntlet.mixin.client.engine;

import com.gauntlet.GauntletCommon;
import com.gauntlet.engine.client.DebugEntryText;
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
    @Unique private final IdentityHashMap<DebugScreenEntry, DebugEntryText> gauntlet$text = new IdentityHashMap<>();
    @Unique private long gauntlet$refreshedAt;
    @Unique private long gauntlet$version;
    @Unique private Level gauntlet$level;
    @Unique private LevelChunk gauntlet$clientChunk;
    @Unique private LevelChunk gauntlet$serverChunk;
    @Unique private long gauntlet$frameNow;
    @Unique private boolean gauntlet$frameExpired;

    @Inject(method = {"reset", "clearChunkCache"}, at = @At("HEAD"))
    private void gauntlet$clear(CallbackInfo ci) {
        gauntlet$text.clear();
        gauntlet$level = null;
        gauntlet$clientChunk = null;
        gauntlet$serverChunk = null;
    }

    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void gauntlet$snapshotFrameClock(CallbackInfo ci) {
        if (!GauntletCommon.config().engineDebugHudCache) {
            return;
        }
        long now = System.nanoTime();
        long version = minecraft.debugEntries.getCurrentlyEnabledVersion();
        gauntlet$frameNow = now;
        gauntlet$frameExpired = now - gauntlet$refreshedAt >= 50_000_000L || gauntlet$version != version;
        if (gauntlet$frameExpired) {
            gauntlet$text.clear();
            gauntlet$refreshedAt = now;
            gauntlet$version = version;
        }
    }

    @WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/debug/DebugScreenEntry;display(Lnet/minecraft/client/gui/components/debug/DebugScreenDisplayer;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/chunk/LevelChunk;)V"))
    private void gauntlet$entry(DebugScreenEntry entry, DebugScreenDisplayer output, Level level, LevelChunk client, LevelChunk server, Operation<Void> original) {
        if (!GauntletCommon.config().engineDebugHudCache) {
            original.call(entry, output, level, client, server);
            return;
        }
        if (level != gauntlet$level || client != gauntlet$clientChunk || server != gauntlet$serverChunk) {
            gauntlet$text.clear();
            gauntlet$refreshedAt = gauntlet$frameNow;
            gauntlet$level = level;
            gauntlet$clientChunk = client;
            gauntlet$serverChunk = server;
        }
        DebugEntryText text = gauntlet$text.get(entry);
        if (text == null) {
            text = new DebugEntryText();
            original.call(entry, text, level, client, server);
            gauntlet$text.put(entry, text);
        }
        text.replay(output);
    }
}
