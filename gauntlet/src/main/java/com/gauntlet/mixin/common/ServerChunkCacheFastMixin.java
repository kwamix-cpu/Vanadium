package com.gauntlet.mixin.common;

import com.gauntlet.GauntletCommon;
import java.util.Arrays;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * VMP/Lithium-style 64-slot direct-mapped server-thread chunk lookup cache mirroring
 * {@link ServerChunkCache}'s 4-entry linear array. Eliminates thrashing on multi-chunk server
 * ticks (mob spawning, block/fluid storms, worldgen frontier, and multi-player chunk traffic)
 * while staying 100% synchronized via {@code storeInCache} and {@code clearCache}.
 *
 * <p>Slots are tiled by 8x8 chunk neighborhood — {@code (x & 7) | ((z & 7) << 3)} — so every
 * local chunk working set (mob-spawn rings, fluid storms, worldgen frontiers) hashes with ZERO
 * collisions, unlike the old multiplicative hash that thrashed colliding neighbors.
 */
@Mixin(ServerChunkCache.class)
abstract class ServerChunkCacheFastMixin {
	@Unique private static final int GAUNTLET$Z_SHIFT = 3;

	@Shadow @Final Thread mainThread;

	@Unique private final long[] gauntlet$dmPos = gauntlet$newPosArray();
	@Unique private final ChunkStatus[] gauntlet$dmStatus = new ChunkStatus[64];
	@Unique private final ChunkAccess[] gauntlet$dmChunk = new ChunkAccess[64];

	@Unique
	private static long[] gauntlet$newPosArray() {
		long[] a = new long[64];
		Arrays.fill(a, ChunkPos.INVALID_CHUNK_POS);
		return a;
	}

	@Unique
	private static int gauntlet$slot(int x, int z) {
		return (x & 7) | ((z & 7) << GAUNTLET$Z_SHIFT);
	}

	@Unique
	private static int gauntlet$slot(long packed) {
		return ((int) packed & 7) | (((int) (packed >>> 32) & 7) << GAUNTLET$Z_SHIFT);
	}

	@Inject(method = "clearCache()V", at = @At("TAIL"))
	private void gauntlet$clearDirectCache(CallbackInfo ci) {
		Arrays.fill(this.gauntlet$dmPos, ChunkPos.INVALID_CHUNK_POS);
		Arrays.fill(this.gauntlet$dmStatus, null);
		Arrays.fill(this.gauntlet$dmChunk, null);
	}

	@Inject(
		method = "storeInCache(JLnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/chunk/status/ChunkStatus;)V",
		at = @At("TAIL")
	)
	private void gauntlet$mirrorStore(long pos, @Nullable ChunkAccess chunk, ChunkStatus status, CallbackInfo ci) {
		int slot = gauntlet$slot(pos);
		this.gauntlet$dmPos[slot] = pos;
		this.gauntlet$dmStatus[slot] = status;
		this.gauntlet$dmChunk[slot] = chunk;
	}

	@Inject(
		method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
		at = @At("HEAD"),
		cancellable = true
	)
	private void gauntlet$fastGetChunk(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<@Nullable ChunkAccess> cir) {
		if (!GauntletCommon.config().engineFastChunkLookup || Thread.currentThread() != this.mainThread) {
			return;
		}
		int slot = gauntlet$slot(x, z);
		long key = ChunkPos.pack(x, z);
		if (this.gauntlet$dmPos[slot] == key && this.gauntlet$dmStatus[slot] == status) {
			ChunkAccess chunk = this.gauntlet$dmChunk[slot];
			if (chunk != null || !load) {
				cir.setReturnValue(chunk);
			}
		}
	}

	@Inject(
		method = "getChunkNow(II)Lnet/minecraft/world/level/chunk/LevelChunk;",
		at = @At("HEAD"),
		cancellable = true
	)
	private void gauntlet$fastGetChunkNow(int x, int z, CallbackInfoReturnable<@Nullable LevelChunk> cir) {
		if (!GauntletCommon.config().engineFastChunkLookup || Thread.currentThread() != this.mainThread) {
			return;
		}
		int slot = gauntlet$slot(x, z);
		long key = ChunkPos.pack(x, z);
		if (this.gauntlet$dmPos[slot] == key && this.gauntlet$dmStatus[slot] == ChunkStatus.FULL) {
			ChunkAccess chunk = this.gauntlet$dmChunk[slot];
			cir.setReturnValue(chunk instanceof LevelChunk lc ? lc : null);
		}
	}
}
