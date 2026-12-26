package com.gauntlet.mixin.common;

import com.gauntlet.engine.chunk.LocalChunkSnapshot;
import com.gauntlet.engine.chunk.LocalChunkTransfer;
import com.gauntlet.engine.chunk.LocalChunkTransferAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ClientboundLevelChunkPacketData.class)
abstract class LocalChunkPacketDataMixin implements LocalChunkTransferAccess {
	@Shadow @Final private byte[] buffer;
	@Shadow private static int calculateChunkSize(LevelChunk chunk) { throw new AssertionError(); }
	@Unique private LocalChunkSnapshot gauntlet$snapshot;

	@Redirect(method = "<init>(Lnet/minecraft/world/level/chunk/LevelChunk;)V", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/network/protocol/game/ClientboundLevelChunkPacketData;calculateChunkSize(Lnet/minecraft/world/level/chunk/LevelChunk;)I"))
	private int gauntlet$capture(LevelChunk chunk) {
		gauntlet$snapshot = LocalChunkTransfer.capture(chunk);
		return gauntlet$snapshot == null ? calculateChunkSize(chunk) : 0;
	}

	@Redirect(method = "<init>(Lnet/minecraft/world/level/chunk/LevelChunk;)V", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/network/protocol/game/ClientboundLevelChunkPacketData;extractChunkData(Lnet/minecraft/network/FriendlyByteBuf;Lnet/minecraft/world/level/chunk/LevelChunk;)V"))
	private void gauntlet$extract(FriendlyByteBuf writer, LevelChunk chunk) {
		if (gauntlet$snapshot == null) ClientboundLevelChunkPacketData.extractChunkData(writer, chunk);
	}

	@Redirect(method = "getReadBuffer", at = @At(value = "FIELD",
		target = "Lnet/minecraft/network/protocol/game/ClientboundLevelChunkPacketData;buffer:[B"))
	private byte[] gauntlet$read(ClientboundLevelChunkPacketData data) {
		return gauntlet$bytes();
	}

	@Override public LocalChunkSnapshot gauntlet$snapshot() { return gauntlet$snapshot; }
	@Override public byte[] gauntlet$bytes() { return gauntlet$snapshot == null ? buffer : gauntlet$snapshot.bytes(); }
}
