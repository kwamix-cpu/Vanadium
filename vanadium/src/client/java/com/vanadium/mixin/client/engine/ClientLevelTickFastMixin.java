package com.vanadium.mixin.client.engine;

import com.vanadium.VanadiumCommon;
import com.vanadium.engine.client.ClientChunkCacheFastAccess;
import com.vanadium.engine.client.ClientChunkStorageFastLookup;
import com.vanadium.engine.common.EntityClassIndex;
import com.vanadium.engine.common.FastChunkLookup;
import java.util.function.BooleanSupplier;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.entity.TransientEntitySectionManager;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Exposes O(1) client chunk array lookup and collidable-entity tracking to common physics/fluid
 * fast paths via {@link FastChunkLookup}.
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelTickFastMixin implements FastChunkLookup {
	@Shadow @Final private ClientChunkCache chunkSource;
	@Shadow @Final private TransientEntitySectionManager<Entity> entityStorage;

	@Unique private int vanadium$collidableEntities;
	@Unique private int vanadium$recountCountdown;

	@Override
	public @Nullable LevelChunk vanadium$getLoadedChunk(int chunkX, int chunkZ) {
		ClientChunkCache src = this.chunkSource;
		if (src instanceof ClientChunkCacheFastAccess access) {
			ClientChunkStorageFastLookup lookup = access.vanadium$storageLookup();
			if (lookup != null) {
				return lookup.vanadium$getChunkIfValid(chunkX, chunkZ);
			}
		}
		return src.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
	}

	@Override
	public boolean vanadium$hasCollidableEntities() {
		return this.vanadium$collidableEntities > 0;
	}

	/**
	 * Authoritative recount, run at most once every 20 ticks (~1 Hz) and skipped entirely while
	 * the counter is zero. {@code addEntity}/{@code removeEntity} keep the counter live between
	 * recounts, but client-side {@code Entity.discard()} unwinds through
	 * {@code EntityInLevelCallback.onRemove} into the section manager without ever calling
	 * {@code ClientLevel.removeEntity(int, RemovalReason)} (only packet-driven removals do), so a
	 * missed decrement would silently disable the empty-entity-collision fast path for the rest
	 * of the session. Removals are the only drift direction: the counter can only end up too
	 * HIGH (safe — the fast path just stands down), never too LOW, because every entity enters
	 * through {@code addEntity}. So {@code collidableEntities == 0} is authoritative and needs no
	 * scan at all, and a positive counter only needs periodic correction of discard() drift —
	 * recovered within one second instead of per-tick entity iteration.
	 */
	@Inject(method = "tick(Ljava/util/function/BooleanSupplier;)V", at = @At("HEAD"))
	private void vanadium$reconcileCollidableEntities(BooleanSupplier shouldTickTime, CallbackInfo ci) {
		if (!VanadiumCommon.config().engineFastCollisions) {
			return;
		}
		if (this.vanadium$collidableEntities == 0) {
			return;
		}
		if (this.vanadium$recountCountdown-- > 0) {
			return;
		}
		this.vanadium$recountCountdown = 20;
		int count = 0;
		for (Entity entity : this.entityStorage.getEntityGetter().getAll()) {
			if (!entity.isRemoved() && EntityClassIndex.canCollideOverride(entity.getClass())) {
				count++;
			}
		}
		this.vanadium$collidableEntities = count;
	}

	@Inject(method = "addEntity", at = @At("RETURN"))
	private void vanadium$onAddEntity(Entity entity, CallbackInfo ci) {
		if (entity != null && EntityClassIndex.canCollideOverride(entity.getClass())) {
			this.vanadium$collidableEntities++;
		}
	}

	@Inject(method = "removeEntity", at = @At("HEAD"))
	private void vanadium$onRemoveEntity(int id, Entity.RemovalReason reason, CallbackInfo ci) {
		if (this.vanadium$collidableEntities > 0) {
			Entity existing = ((ClientLevel) (Object) this).getEntity(id);
			if (existing != null && EntityClassIndex.canCollideOverride(existing.getClass())) {
				this.vanadium$collidableEntities--;
			}
		}
	}
}
