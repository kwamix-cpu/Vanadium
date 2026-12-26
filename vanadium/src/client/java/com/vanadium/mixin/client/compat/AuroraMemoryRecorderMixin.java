package com.vanadium.mixin.client.compat;

import com.vanadium.VanadiumCommon;
import com.vanadium.engine.client.ReplayTeamEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Aurora 3.13 Memory keyframes rebuild every scoreboard team on the render thread. */
@Pseudo
@Mixin(targets = "com.aurora.client.memory.MemoryRecorder", remap = false)
abstract class AuroraMemoryRecorderMixin {
	@Unique private static volatile ReplayTeamEncoder vanadium$replayTeams = new ReplayTeamEncoder();

	@Inject(method = {"stop()V", "onDisconnect()V"}, at = @At("HEAD"), require = 0)
	private static void vanadium$endSession(CallbackInfo ci) {
		// A disconnect can arrive on the network thread. Don't mutate a cache in use.
		vanadium$replayTeams = new ReplayTeamEncoder();
	}

	@Redirect(method = "write(BLnet/minecraft/network/ConnectionProtocol;Lnet/minecraft/network/protocol/Packet;Z)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/network/codec/StreamCodec;encode(Ljava/lang/Object;Ljava/lang/Object;)V"),
		require = 0)
	private static void vanadium$encodeSnapshot(StreamCodec<Object, Object> encoder, Object destination, Object value,
											   byte kind, ConnectionProtocol phase, Packet<?> packet, boolean header) {
		// MemoryRecordKind.STATE is 1. Leave live packets, headers and other record kinds alone.
		if (kind == 1 && !header && phase == ConnectionProtocol.PLAY && value == packet
				&& value instanceof ClientboundSetPlayerTeamPacket team && destination instanceof ByteBuf output
				&& RenderSystem.isOnRenderThread() && VanadiumCommon.config().networkFastVarInt) {
			vanadium$replayTeams.encode(encoder, output, team);
		} else {
			encoder.encode(destination, value);
		}
	}
}
