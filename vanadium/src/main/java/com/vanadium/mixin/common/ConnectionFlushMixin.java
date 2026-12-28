package com.vanadium.mixin.common;

import com.vanadium.VanadiumCommon;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.local.LocalChannel;
import io.netty.handler.flush.FlushConsolidationHandler;
import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Consolidates outbound Netty flushes triggered during inbound packet-read bursts while keeping
 * explicit game/server-thread flushes immediate ({@code consolidateWhenNoReadInProgress = false})
 * and draining pending writes before compression, encryption, or protocol-state transitions.
 */
@Mixin(Connection.class)
abstract class ConnectionFlushMixin {
	@Shadow private Channel channel;

	@Inject(method = "configurePacketHandler", at = @At("HEAD"))
	private void vanadium$batchFlushes(ChannelPipeline pipeline, CallbackInfo ci) {
		// In-memory LocalChannel has no socket syscalls to coalesce; keeping its pipeline clean
		// also avoids interfering with LocalChunkTransfer's strict vanilla-pipeline check.
		if (VanadiumCommon.config().networkFlushConsolidation
			&& !(pipeline.channel() instanceof LocalChannel)
			&& pipeline.get(FlushConsolidationHandler.class) == null) {
			pipeline.addFirst("vanadium_flush", new FlushConsolidationHandler(256, false));
		}
	}

	@Inject(method = "setupCompression", at = @At("HEAD"))
	private void vanadium$flushBeforeCompression(CallbackInfo ci) {
		vanadium$flushActiveChannel();
	}

	@Inject(method = "setEncryptionKey", at = @At("HEAD"))
	private void vanadium$flushBeforeEncryption(CallbackInfo ci) {
		vanadium$flushActiveChannel();
	}

	@Inject(method = "setupOutboundProtocol", at = @At("HEAD"))
	private void vanadium$flushBeforeProtocolSwitch(CallbackInfo ci) {
		vanadium$flushActiveChannel();
	}

	@Unique
	private void vanadium$flushActiveChannel() {
		Channel ch = this.channel;
		if (ch != null && ch.isActive()) {
			// Flush from the FlushConsolidationHandler's own context so the flush goes directly to
			// HeadContext and is never deferred when readInProgress == true (e.g., protocol or
			// compression switches triggered synchronously inside channelRead).
			ChannelHandlerContext ctx = ch.pipeline().context("vanadium_flush");
			if (ctx != null) {
				ctx.flush();
			} else {
				ch.flush();
			}
		}
	}
}
