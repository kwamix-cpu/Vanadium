package com.vanadium.mixin.common;

import com.vanadium.engine.chunk.LocalChunkTransferAccess;
import net.minecraft.network.Connection;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(ServerCommonPacketListenerImpl.class)
abstract class LocalChunkListenerMixin implements LocalChunkTransferAccess.Listener {
	@Shadow @Final protected Connection connection;

	@Override public Connection vanadium$connection() { return connection; }
}
