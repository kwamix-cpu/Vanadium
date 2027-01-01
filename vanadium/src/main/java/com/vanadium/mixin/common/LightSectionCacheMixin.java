package com.vanadium.mixin.common;

import com.vanadium.core.lighting.ShardedCowLongObjectMap;
import com.vanadium.engine.common.LightMapStorageAccess;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.lighting.DataLayerStorageMap;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;

/**
 * Replaces {@link DataLayerStorageMap}'s monolithic {@code Long2ObjectOpenHashMap} (whose
 * {@code clone()} on every {@code swapSectionMap()} allocates 256 KB–1 MB G1 humongous arrays)
 * with a 64-shard lazy copy-on-write {@link ShardedCowLongObjectMap}, paired with an O(1) 1-entry
 * MRU register plus 16-slot direct-mapped section cache.
 */
@Mixin(value = DataLayerStorageMap.class, priority = 500)
abstract class LightSectionCacheMixin implements LightMapStorageAccess {
	@Unique private static final int VANADIUM$MASK = 15;

	@Shadow private boolean cacheEnabled;
	@Shadow @Final protected Long2ObjectOpenHashMap<DataLayer> map;

	@Shadow public abstract void clearCache();

	@Unique private volatile ShardedCowLongObjectMap<DataLayer> vanadium$sharded;
	@Unique private long vanadium$mruKey = Long.MAX_VALUE;
	@Unique private @Nullable DataLayer vanadium$mruLayer;
	@Unique private final long[] vanadium$dmKeys = vanadium$newEmptyKeys();
	@Unique private final @Nullable DataLayer[] vanadium$dmLayers = new DataLayer[16];

	@Unique
	private static long[] vanadium$newEmptyKeys() {
		long[] k = new long[16];
		Arrays.fill(k, Long.MAX_VALUE);
		return k;
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void vanadium$initSharded(Long2ObjectOpenHashMap<DataLayer> initialMap, CallbackInfo ci) {
		if (initialMap == LightMapStorageAccess.EMPTY_LIGHT_MAP) {
			// Populated immediately by Sky/BlockLightMapCopyMixin via vanadium$setShardedMap().
			return;
		}
		ShardedCowLongObjectMap<DataLayer> sharded = new ShardedCowLongObjectMap<>();
		if (initialMap != null && !initialMap.isEmpty()) {
			for (Long2ObjectMap.Entry<DataLayer> entry : initialMap.long2ObjectEntrySet()) {
				sharded.put(entry.getLongKey(), entry.getValue());
			}
			initialMap.clear();
		}
		this.vanadium$sharded = sharded;
	}

	@Override
	public ShardedCowLongObjectMap<DataLayer> vanadium$snapshotMap() {
		ShardedCowLongObjectMap<DataLayer> s = this.vanadium$sharded;
		if (s == null) {
			s = new ShardedCowLongObjectMap<>();
			this.vanadium$sharded = s;
		}
		return s.snapshot();
	}

	@Override
	public void vanadium$setShardedMap(ShardedCowLongObjectMap<DataLayer> sharded) {
		this.vanadium$sharded = sharded;
		clearCache();
	}

	@Inject(method = "clearCache", at = @At("TAIL"))
	private void vanadium$clearDirectCache(CallbackInfo ci) {
		this.vanadium$mruKey = Long.MAX_VALUE;
		this.vanadium$mruLayer = null;
		Arrays.fill(this.vanadium$dmKeys, Long.MAX_VALUE);
		Arrays.fill(this.vanadium$dmLayers, null);
	}

	/**
	 * Updates only the cache entries that can ever hold {@code sectionPos} after a map mutation,
	 * instead of wiping all 16 direct-mapped slots like {@code clearCache()}. Also republishes
	 * cached-null entries when a layer appears or disappears for that section.
	 */
	@Unique
	private void vanadium$updateSlot(long sectionPos, @Nullable DataLayer layer) {
		if (sectionPos == this.vanadium$mruKey) {
			this.vanadium$mruLayer = layer;
		}
		if (sectionPos != Long.MAX_VALUE) {
			// Long.MAX_VALUE is vanilla's empty-slot sentinel, never a real SectionPos key.
			int slot = (int) (sectionPos ^ (sectionPos >>> 20) ^ (sectionPos >>> 40)) & VANADIUM$MASK;
			this.vanadium$dmKeys[slot] = sectionPos;
			this.vanadium$dmLayers[slot] = layer;
		}
	}

	/**
	 * @author Vanadium
	 * @reason Copy-on-write sharded light map avoids cloning the entire world map on swapSectionMap.
	 */
	@Overwrite
	public DataLayer copyDataLayer(long sectionPos) {
		ShardedCowLongObjectMap<DataLayer> s = this.vanadium$sharded;
		DataLayer existing = s != null ? s.get(sectionPos) : this.map.get(sectionPos);
		DataLayer copy = existing.copy();
		if (s != null) {
			s.put(sectionPos, copy);
		} else {
			this.map.put(sectionPos, copy);
		}
		vanadium$updateSlot(sectionPos, copy);
		return copy;
	}

	/**
	 * @author Vanadium
	 * @reason Direct lookup on sharded copy-on-write light map.
	 */
	@Overwrite
	public boolean hasLayer(long sectionPos) {
		ShardedCowLongObjectMap<DataLayer> s = this.vanadium$sharded;
		return s != null ? s.containsKey(sectionPos) : this.map.containsKey(sectionPos);
	}

	/**
	 * @author Vanadium
	 * @reason O(1) MRU + 16-slot direct-mapped cache (including cached-null entries for unlit air
	 * sections) backed by sharded copy-on-write light map.
	 */
	@Overwrite
	public @Nullable DataLayer getLayer(long sectionPos) {
		if (this.cacheEnabled) {
			if (sectionPos == this.vanadium$mruKey) {
				return this.vanadium$mruLayer;
			}
			int slot = (int) (sectionPos ^ (sectionPos >>> 20) ^ (sectionPos >>> 40)) & VANADIUM$MASK;
			if (sectionPos == this.vanadium$dmKeys[slot]) {
				DataLayer hit = this.vanadium$dmLayers[slot];
				this.vanadium$mruKey = sectionPos;
				this.vanadium$mruLayer = hit;
				return hit;
			}
			ShardedCowLongObjectMap<DataLayer> s = this.vanadium$sharded;
			DataLayer layer = s != null ? s.get(sectionPos) : this.map.get(sectionPos);
			if (sectionPos != Long.MAX_VALUE) {
				// Long.MAX_VALUE is vanilla's empty-slot sentinel, never a real SectionPos key;
				// caching it would collide with the "no entry" marker. Every other miss (including
				// null = unlit air) is cacheable because every mutation path re-publishes the
				// exact slot via vanadium$updateSlot.
				this.vanadium$mruKey = sectionPos;
				this.vanadium$mruLayer = layer;
				this.vanadium$dmKeys[slot] = sectionPos;
				this.vanadium$dmLayers[slot] = layer;
			}
			return layer;
		}
		ShardedCowLongObjectMap<DataLayer> s = this.vanadium$sharded;
		return s != null ? s.get(sectionPos) : this.map.get(sectionPos);
	}

	/**
	 * @author Vanadium
	 * @reason Copy-on-write sharded removal without cloning untouched shards.
	 */
	@Overwrite
	public @Nullable DataLayer removeLayer(long sectionPos) {
		ShardedCowLongObjectMap<DataLayer> s = this.vanadium$sharded;
		DataLayer removed = s != null ? s.remove(sectionPos) : this.map.remove(sectionPos);
		vanadium$updateSlot(sectionPos, null);
		return removed;
	}

	/**
	 * @author Vanadium
	 * @reason Copy-on-write sharded insertion without cloning untouched shards.
	 */
	@Overwrite
	public void setLayer(long sectionPos, DataLayer layer) {
		ShardedCowLongObjectMap<DataLayer> s = this.vanadium$sharded;
		if (s != null) {
			s.put(sectionPos, layer);
		} else {
			this.map.put(sectionPos, layer);
		}
		vanadium$updateSlot(sectionPos, layer);
	}
}
