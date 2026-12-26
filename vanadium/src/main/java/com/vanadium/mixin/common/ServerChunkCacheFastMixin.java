package com.vanadium.mixin.common;

import com.vanadium.VanadiumCommon;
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
	@Unique private static final int VANADIUM$Z_SHIFT = 3;

	@Shadow @Final Thread mainThread;

	@Unique private final long[] vanadium$dmPos = vanadium$newPosArray();
	@Unique private final ChunkStatus[] vanadium$dmStatus = new ChunkStatus[64];
	@Unique private final ChunkAccess[] vanadium$dmChunk = new ChunkAccess[64];

	@Unique
	private static long[] vanadium$newPosArray() {
		long[] a = new long[64];
		Arrays.fill(a, ChunkPos.INVALID_CHUNK_POS);
		return a;
	}

	@Unique
	private static int vanadium$slot(int x, int z) {
		return (x & 7) | ((z & 7) << VANADIUM$Z_SHIFT);
	}

	@Unique
	private static int vanadium$slot(long packed) {
		return ((int) packed & 7) | (((int) (packed >>> 32) & 7) << VANADIUM$Z_SHIFT);
	}

	@Inject(method = "clearCache()V", at = @At("TAIL"))
	private void vanadium$clearDirectCache(CallbackInfo ci) {
		Arrays.fill(this.vanadium$dmPos, ChunkPos.INVALID_CHUNK_POS);
		Arrays.fill(this.vanadium$dmStatus, null);
		Arrays.fill(this.vanadium$dmChunk, null);
	}

	@Inject(
		method = "storeInCache(JLnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/world/level/chunk/status/ChunkStatus;)V",
		at = @At("TAIL")
	)
	private void vanadium$mirrorStore(long pos, @Nullable ChunkAccess chunk, ChunkStatus status, CallbackInfo ci) {
		int slot = vanadium$slot(pos);
		this.vanadium$dmPos[slot] = pos;
		this.vanadium$dmStatus[slot] = status;
		this.vanadium$dmChunk[slot] = chunk;
	}

	@Inject(
		method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
		at = @At("HEAD"),
		cancellable = true
	)
	private void vanadium$fastGetChunk(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<@Nullable ChunkAccess> cir) {
		if (!VanadiumCommon.config().engineFastChunkLookup || Thread.currentThread() != this.mainThread) {
			return;
		}
		int slot = vanadium$slot(x, z);
		long key = ChunkPos.pack(x, z);
		if (this.vanadium$dmPos[slot] == key && this.vanadium$dmStatus[slot] == status) {
			ChunkAccess chunk = this.vanadium$dmChunk[slot];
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
	private void vanadium$fastGetChunkNow(int x, int z, CallbackInfoReturnable<@Nullable LevelChunk> cir) {
		if (!VanadiumCommon.config().engineFastChunkLookup || Thread.currentThread() != this.mainThread) {
			return;
		}
		int slot = vanadium$slot(x, z);
		long key = ChunkPos.pack(x, z);
		if (this.vanadium$dmPos[slot] == key && this.vanadium$dmStatus[slot] == ChunkStatus.FULL) {
			ChunkAccess chunk = this.vanadium$dmChunk[slot];
			cir.setReturnValue(chunk instanceof LevelChunk lc ? lc : null);
		}
	}
}
