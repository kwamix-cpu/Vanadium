package com.gauntlet.mixin.client.terrain;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.terrain.TerrainUploadQueue;
import com.gauntlet.core.terrain.UberBufferPolicy;
import com.gauntlet.render.terrain.SectionMeshRenderCache;
import com.gauntlet.render.terrain.UberGpuBufferBudgetControl;
import com.gauntlet.render.terrain.UberGpuBufferSlot;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.vertex.StagingBuffer;
import com.mojang.blaze3d.vertex.TlsfAllocator;
import com.mojang.blaze3d.vertex.UberGpuBuffer;
import com.mojang.datafixers.util.Pair;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import java.util.List;
import java.util.Map;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mirrors {@code allocationMap} writes onto the key mesh's {@link SectionMeshRenderCache}
 * slot and exposes atomic overflow deferral so {@code uploadTerrainBuffersToGpu()} can pace
 * large chunk-rebuild / chunk-flight GPU upload bursts across frames on both OpenGL and Vulkan.
 */
@Mixin(UberGpuBuffer.class)
public abstract class TerrainUberGpuBufferMixin implements UberGpuBufferSlot, UberGpuBufferBudgetControl {
	@Shadow @Final private List<Pair<TlsfAllocator, ?>> nodes;
	@Shadow @Final private Object2ObjectOpenHashMap<Object, Object> stagedAllocations;
	@Shadow @Final private ObjectOpenHashSet<Object> skippedStagedAllocations;
	@Shadow @Final private Map<Object, TlsfAllocator.Allocation> allocationMap;
	@Shadow @Final private int alignSize;

	@Unique private int gauntlet$slot = -1;
	@Unique private int gauntlet$epoch;
	@Unique private Object2ObjectOpenHashMap<Object, Object> gauntlet$deferred;

	@Override
	public void gauntlet$assignSlot(int slot, int epoch) {
		gauntlet$slot = slot;
		gauntlet$epoch = epoch;
	}

	@Override
	public int gauntlet$stagedCount() {
		return this.stagedAllocations.size();
	}

	@Override
	public boolean gauntlet$hasSkippedStaged() {
		return !this.skippedStagedAllocations.isEmpty();
	}

	@Override
	public void gauntlet$collectStaged(TerrainUploadQueue queue, int layerBit) {
		queue.collect(layerBit, stagedAllocations.keySet(), skippedStagedAllocations);
	}

	@Override
	public void gauntlet$deferUnselected(TerrainUploadQueue queue) {
		if (stagedAllocations.isEmpty()) return;
		var it = stagedAllocations.object2ObjectEntrySet().fastIterator();
		while (it.hasNext()) {
			var entry = it.next();
			Object key = entry.getKey();
			if (queue.admitted(key) || skippedStagedAllocations.contains(key)) continue;
			if (gauntlet$deferred == null) gauntlet$deferred = new Object2ObjectOpenHashMap<>(stagedAllocations.size());
			gauntlet$deferred.put(key, entry.getValue());
			it.remove();
		}
	}

	@Unique
	private static void gauntlet$closeEntry(Object entry) {
		if (entry instanceof AutoCloseable closeable) {
			try {
				closeable.close();
			} catch (Exception ignored) {
			}
		}
	}

	/**
	 * If an upload callback inside {@code uploadStagedAllocations} swaps in a newer mesh and
	 * releases an older mesh via {@code removeAllocation(oldMesh)} while {@code oldMesh} is held
	 * in {@link #gauntlet$deferred}, drop and close its deferred entry immediately. Otherwise
	 * {@code uploadStagedAllocations} would clear {@code skippedStagedAllocations} before
	 * {@link #gauntlet$restoreDeferred()} ran, resurrecting a closed {@code CompiledSectionMesh}.
	 */
	@Inject(method = "removeAllocation", at = @At("HEAD"))
	private void gauntlet$dropDeferredOnRemove(Object key, CallbackInfo ci) {
		Object2ObjectOpenHashMap<Object, Object> def = this.gauntlet$deferred;
		if (def != null && !def.isEmpty()) {
			Object entry = def.remove(key);
			if (entry != null) {
				gauntlet$closeEntry(entry);
			}
		}
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void gauntlet$closeDeferredEntries(CallbackInfo ci) {
		Object2ObjectOpenHashMap<Object, Object> def = this.gauntlet$deferred;
		if (def != null && !def.isEmpty()) {
			for (Object entry : def.values()) {
				gauntlet$closeEntry(entry);
			}
			def.clear();
		}
	}

	@Override
	public void gauntlet$restoreDeferred() {
		Object2ObjectOpenHashMap<Object, Object> def = this.gauntlet$deferred;
		if (def != null && !def.isEmpty()) {
			for (Map.Entry<Object, Object> e : def.entrySet()) {
				Object key = e.getKey();
				Object entry = e.getValue();
				if (this.skippedStagedAllocations.contains(key)) {
					gauntlet$closeEntry(entry);
				} else {
					Object prev = this.stagedAllocations.put(key, entry);
					if (prev != null && prev != entry) {
						gauntlet$closeEntry(prev);
					}
				}
			}
			def.clear();
		}
	}

	/**
	 * In-place GPU upload fast path (B1): when a staged key already owns a live TLSF allocation
	 * with sufficient usable capacity (the exact case for translucent index re-sorts, which re-upload
	 * the same mesh key at the same byte size), copy directly into its existing heap offset, run its
	 * upload callback, close and remove the staged entry before vanilla's free-and-reallocate loop.
	 * Eliminates TLSF churn, allocation-map updates, topology bumps, and full chunk draw-plan rebuilds.
	 */
	@Inject(
		method = "uploadStagedAllocations",
		at = @At(
			value = "INVOKE",
			shift = At.Shift.AFTER,
			target = "Lcom/mojang/blaze3d/vertex/StagingBuffer$Uploader;checkValidFor(Lcom/mojang/blaze3d/vertex/StagingBuffer;)V"
		)
	)
	@SuppressWarnings({"unchecked", "rawtypes"})
	private void gauntlet$uploadInPlace(GpuDevice device, StagingBuffer.Uploader uploader, CallbackInfoReturnable<Boolean> cir) {
		if (this.stagedAllocations.isEmpty() || !GauntletCommon.config().terrainEngineEnabled) {
			return;
		}
		ObjectIterator<Object2ObjectMap.Entry<Object, Object>> it = this.stagedAllocations.object2ObjectEntrySet().fastIterator();
		while (it.hasNext()) {
			Object2ObjectMap.Entry<Object, Object> mapEntry = it.next();
			Object key = mapEntry.getKey();
			if (this.skippedStagedAllocations.contains(key)) {
				continue;
			}
			TlsfAllocator.Allocation existing = this.allocationMap.get(key);
			if (existing == null || existing.isFreed()) {
				continue;
			}
			Object rawEntry = mapEntry.getValue();
			if (!(rawEntry instanceof UberGpuBuffer.StagedAllocationEntry<?> entry)) {
				continue;
			}
			if (!(existing.getHeap() instanceof TerrainUberGpuBufferHeapAccessor heap)) {
				continue;
			}
			long size = entry.buffer().size();
			if (!UberBufferPolicy.canUploadInPlace(existing.getSize(), this.alignSize, size)) {
				continue;
			}
			// Remove before copyTo so a throwing upload never leaves a closed entry behind in stagedAllocations.
			it.remove();
			try {
				uploader.copyTo(entry.buffer(), heap.getGauntletGpuBuffer(), existing.getOffsetFromHeap());
				UberGpuBuffer.UploadCallback cb = entry.callback();
				if (cb != null) {
					cb.bufferHasBeenUploaded(key);
				}
			} finally {
				entry.close();
			}
		}
	}

	@WrapOperation(
		method = "uploadStagedAllocations",
		at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")
	)
	private Object gauntlet$mirrorPut(Map<Object, Object> map, Object key, Object value, Operation<Object> original) {
		Object previous = original.call(map, key, value);
		if (gauntlet$slot >= 0 && key instanceof SectionMeshRenderCache cache && value instanceof TlsfAllocator.Allocation allocation) {
			cache.gauntlet$setAllocation(gauntlet$slot, gauntlet$epoch, allocation);
		}
		return previous;
	}

	/**
	 * @author Gauntlet
	 * @reason Mirrors {@code allocationMap} removal onto {@link SectionMeshRenderCache} and uses an
	 *         indexed loop over {@link #nodes} instead of allocating an {@code ArrayList$Itr} on
	 *         every freed chunk mesh (~2.1 MB / 6 s in {@code chunk_rebuild_burst}).
	 */
	@Overwrite
	private void freeAllocation(Object key) {
		TlsfAllocator.Allocation allocation = this.allocationMap.remove(key);
		if (gauntlet$slot >= 0 && key instanceof SectionMeshRenderCache cache) {
			cache.gauntlet$setAllocation(gauntlet$slot, gauntlet$epoch, null);
		}
		if (allocation != null) {
			TlsfAllocator.Heap heap = allocation.getHeap();
			List<Pair<TlsfAllocator, ?>> list = this.nodes;
			for (int i = 0, n = list.size(); i < n; i++) {
				Pair<TlsfAllocator, ?> node = list.get(i);
				if (node.getSecond() == heap) {
					node.getFirst().free(allocation);
					return;
				}
			}
		}
	}
}
