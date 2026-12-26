package com.vanadium.mixin.client.culling;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.culling.EntityOcclusionManager;
import com.vanadium.render.culling.FastShadowCache;
import com.vanadium.render.culling.ParticleCullingManager;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import java.util.Deque;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Coordinates targeted occlusion invalidation and time-sliced {@link ClientLevel#pollLightUpdates()}
 * draining so mass light-queue spikes (teleports, chunk rebuild bursts, fast flight) never stall
 * the render thread by draining 1,000+ queued runnables in a single frame.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelCullingMixin {
	@Unique private static final long VANADIUM$LIGHT_DRAIN_MAX_NS = 1_200_000L; // 1.2 ms cap per frame
	@Unique private static final long VANADIUM$LIGHT_DRAIN_HIGH_NS = 2_400_000L; // 2.4 ms cap under heavy backlog
	@Unique private static final long VANADIUM$LIGHT_DRAIN_CRITICAL_NS = 4_000_000L; // 4.0 ms cap under extreme backlog
	@Unique private static final long VANADIUM$LIGHT_INVALIDATE_INTERVAL_NS = 50_000_000L; // 20 Hz rate limit during sustained drains
	@Unique private static final int VANADIUM$LIGHT_DRAIN_MIN_ITEMS = 16;

	@Unique private long vanadium$lastLightInvalidateNs;
	@Unique private boolean vanadium$lightInvalidateInit;

	@Shadow @Final private Deque<Runnable> lightUpdateQueue;

	@Inject(method = "setBlocksDirty", at = @At("HEAD"))
	private void vanadium$blocksDirty(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
		if (oldState != newState) {
			FastShadowCache.bumpTerrainEpoch();
		}
		if (!EntityOcclusionManager.sameOcclusionOpacity(oldState, newState)) {
			EntityOcclusionManager.blockChanged(pos.getX(), pos.getY(), pos.getZ());
		}
	}

	@Inject(method = "sendBlockUpdated", at = @At("HEAD"))
	private void vanadium$blockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags, CallbackInfo ci) {
		if (oldState != newState) {
			FastShadowCache.bumpTerrainEpoch();
		}
		if (!EntityOcclusionManager.sameOcclusionOpacity(oldState, newState)) {
			EntityOcclusionManager.blockChanged(pos.getX(), pos.getY(), pos.getZ());
		}
	}

	@Inject(method = "setServerVerifiedBlockState", at = @At("HEAD"))
	private void vanadium$serverBlockState(BlockPos pos, BlockState newState, int flags, CallbackInfo ci) {
		BlockState oldState = ((ClientLevel) (Object) this).getBlockState(pos);
		if (oldState != newState) {
			FastShadowCache.bumpTerrainEpoch();
		}
		if (!EntityOcclusionManager.sameOcclusionOpacity(oldState, newState)) {
			EntityOcclusionManager.blockChanged(pos.getX(), pos.getY(), pos.getZ());
		}
	}

	@Inject(method = "onChunkLoaded", at = @At("HEAD"))
	private void vanadium$chunkLoaded(ChunkPos pos, CallbackInfo ci) {
		FastShadowCache.bumpTerrainEpoch();
		FastShadowCache.bumpLightEpoch();
		ParticleCullingManager.invalidateLight();
		EntityOcclusionManager.chunkChanged(pos.x(), pos.z());
	}

	@Inject(method = "unload", at = @At("HEAD"))
	private void vanadium$chunkUnloaded(LevelChunk chunk, CallbackInfo ci) {
		FastShadowCache.bumpTerrainEpoch();
		FastShadowCache.bumpLightEpoch();
		ParticleCullingManager.invalidateLight();
		ChunkPos pos = chunk.getPos();
		EntityOcclusionManager.chunkChanged(pos.x(), pos.z());
	}

	@Inject(method = "pollLightUpdates", at = @At("HEAD"), cancellable = true)
	private void vanadium$pacedLightDrain(CallbackInfo ci) {
		int size = this.lightUpdateQueue.size();
		if (size == 0) {
			ci.cancel();
			return;
		}
		long startNs = System.nanoTime();
		var budget = VanadiumPacerRuntime.budget();
		boolean shared = budget.sharingOptionalWork();
		if (!VanadiumCommon.config().framePacerAdaptiveUploadBudget || (size <= 48 && !shared)) {
			vanadium$invalidateLightCaches(startNs, true);
			return;
		}
		// Vanilla drains the ENTIRE queue in one frame once size >= 1000 (causing 15-35 ms spikes).
		// Time-slice large bursts against the frame's streaming deadline, with smooth backlog
		// escalation so sustained multiplayer light storms can never accumulate unboundedly.
		long maxBudgetNs;
		int target;
		if (size >= 8192) {
			maxBudgetNs = VANADIUM$LIGHT_DRAIN_CRITICAL_NS;
			target = Math.min(size, 1024);
		} else if (size >= 2048) {
			maxBudgetNs = VANADIUM$LIGHT_DRAIN_HIGH_NS;
			target = Math.min(size, 512);
		} else if (size >= 1000) {
			maxBudgetNs = VANADIUM$LIGHT_DRAIN_MAX_NS;
			target = Math.min(size, 256);
		} else {
			maxBudgetNs = VANADIUM$LIGHT_DRAIN_MAX_NS;
			target = Math.max(VANADIUM$LIGHT_DRAIN_MIN_ITEMS, size / 8);
		}
		long streamingDeadline = VanadiumPacerRuntime.peekStreamingDeadlineNs(startNs);
		if (shared) {
			// Escalate under sustained pressure, but preserve FIFO and charge the whole drain.
			long allowance = budget.remainingOptionalNs();
			if (size >= 2048) allowance = Math.max(allowance, size >= 8192 ? 800_000L : 400_000L);
			maxBudgetNs = Math.min(maxBudgetNs, allowance);
		}
		long deadlineNs = Math.min(startNs + maxBudgetNs, streamingDeadline);
		int done = 0;
		while (done < target) {
			Runnable r = this.lightUpdateQueue.poll();
			if (r == null) {
				break;
			}
			r.run();
			done++;
			if ((shared ? done == 1 || (done & 3) == 0 : done >= VANADIUM$LIGHT_DRAIN_MIN_ITEMS && (done & 7) == 0)
				&& System.nanoTime() >= deadlineNs) {
				break;
			}
		}
		// Force invalidation when the burst completes; otherwise rate-limit to 20 Hz so multi-frame
		// throttled drains don't nuke shadow and particle light caches on every 240 FPS frame.
		budget.chargeOptional(System.nanoTime() - startNs);
		vanadium$invalidateLightCaches(startNs, this.lightUpdateQueue.isEmpty());
		ci.cancel();
	}

	@Unique
	private void vanadium$invalidateLightCaches(long nowNs, boolean force) {
		if (force || !vanadium$lightInvalidateInit || (nowNs - vanadium$lastLightInvalidateNs) >= VANADIUM$LIGHT_INVALIDATE_INTERVAL_NS) {
			vanadium$lastLightInvalidateNs = nowNs;
			vanadium$lightInvalidateInit = true;
			ParticleCullingManager.invalidateLight();
			FastShadowCache.bumpLightEpoch();
		}
	}

	@Inject(method = "tickEntities", at = @At("RETURN"))
	private void vanadium$leashes(CallbackInfo ci) {
		EntityOcclusionManager.trackLeashes((ClientLevel) (Object) this);
	}
}
