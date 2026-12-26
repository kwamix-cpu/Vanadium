package com.gauntlet.mixin.common;

import com.gauntlet.engine.common.LightPacketOwnership;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.BitSet;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tracks whether a {@link ClientboundLightUpdatePacketData} was decoded from the network
 * ({@code 0}: exclusively owned by the receiving client) or constructed server-side
 * ({@code 1}: exclusively owned only in unpublished singleplayer), using a one-shot
 * {@link VarHandle} CAS ({@code -> 2}) so {@code ClientPacketListener#readSectionList} can hand
 * section {@code byte[]} buffers directly to {@code DataLayer} without redundant cloning.
 */
@Mixin(ClientboundLightUpdatePacketData.class)
abstract class LightPacketOwnershipMixin implements LightPacketOwnership {
	@Unique
	private static final VarHandle GAUNTLET$OWNERSHIP = gauntlet$resolveOwnershipHandle();

	// 0 = network-decoded (exclusive to client), 1 = server-constructed, 2 = already claimed
	@Unique
	private volatile int gauntlet$ownership;

	@Unique
	private static VarHandle gauntlet$resolveOwnershipHandle() {
		try {
			MethodHandles.Lookup lookup = MethodHandles.lookup();
			return lookup.findVarHandle(lookup.lookupClass(), "gauntlet$ownership", int.class);
		} catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	@Inject(
		method = "<init>(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/lighting/LevelLightEngine;Ljava/util/BitSet;Ljava/util/BitSet;)V",
		at = @At("RETURN")
	)
	private void gauntlet$markServerConstructed(
		ChunkPos pos, LevelLightEngine lightEngine, BitSet skyMask, BitSet blockMask, CallbackInfo ci
	) {
		this.gauntlet$ownership = 1;
	}

	@Override
	public boolean gauntlet$claimByteOwnership(boolean allowLocalServerPacket) {
		int cur = this.gauntlet$ownership;
		if (cur == 0) {
			return GAUNTLET$OWNERSHIP.compareAndSet(this, 0, 2);
		}
		if (cur == 1 && allowLocalServerPacket) {
			return GAUNTLET$OWNERSHIP.compareAndSet(this, 1, 2);
		}
		return false;
	}
}
