package com.vanadium.mixin.client.terrain;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.terrain.TerrainUploadQueue;
import com.vanadium.core.terrain.UberBufferPolicy;
import com.vanadium.render.terrain.SectionMeshRenderCache;
import com.vanadium.render.terrain.UberGpuBufferBudgetControl;
import com.vanadium.render.terrain.UberGpuBufferSlot;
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
@Mixin(value = UberGpuBuffer.class, priority = 500)
public abstract class TerrainUberGpuBufferMixin implements UberGpuBufferSlot, UberGpuBufferBudgetControl {
	@Shadow @Final private List<Pair<TlsfAllocator, ?>> nodes;
	@Shadow @Final private Object2ObjectOpenHashMap<Object, Object> stagedAllocations;
	@Shadow @Final private ObjectOpenHashSet<Object> skippedStagedAllocations;
	@Shadow @Final private Map<Object, TlsfAllocator.Allocation> allocationMap;
	@Shadow @Final private int alignSize;

	@Unique private int vanadium$slot = -1;
	@Unique private int vanadium$epoch;
	@Unique private Object2ObjectOpenHashMap<Object, Object> vanadium$deferred;

	@Override
	public void vanadium$assignSlot(int slot, int epoch) {
		vanadium$slot = slot;
		vanadium$epoch = epoch;
	}

	@Override
	public int vanadium$stagedCount() {
		return this.stagedAllocations.size();
	}

	@Override
	public boolean vanadium$hasSkippedStaged() {
		return !this.skippedStagedAllocations.isEmpty();
	}

	@Override
	public void vanadium$collectStaged(TerrainUploadQueue queue, int layerBit) {
		queue.collect(layerBit, stagedAllocations.keySet(), skippedStagedAllocations);
	}

	@Override
	public void vanadium$deferUnselected(TerrainUploadQueue queue) {
		if (stagedAllocations.isEmpty()) return;
		var it = stagedAllocations.object2ObjectEntrySet().fastIterator();
		while (it.hasNext()) {
			var entry = it.next();
			Object key = entry.getKey();
			if (queue.admitted(key) || skippedStagedAllocations.contains(key)) continue;
			if (vanadium$deferred == null) vanadium$deferred = new Object2ObjectOpenHashMap<>(stagedAllocations.size());
			vanadium$deferred.put(key, entry.getValue());
			it.remove();
		}
	}

	@Unique
	private static void vanadium$closeEntry(Object entry) {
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
	 * in {@link #vanadium$deferred}, drop and close its deferred entry immediately. Otherwise
	 * {@code uploadStagedAllocations} would clear {@code skippedStagedAllocations} before
	 * {@link #vanadium$restoreDeferred()} ran, resurrecting a closed {@code CompiledSectionMesh}.
	 */
	@Inject(method = "removeAllocation", at = @At("HEAD"))
	private void vanadium$dropDeferredOnRemove(Object key, CallbackInfo ci) {
		Object2ObjectOpenHashMap<Object, Object> def = this.vanadium$deferred;
		if (def != null && !def.isEmpty()) {
			Object entry = def.remove(key);
			if (entry != null) {
				vanadium$closeEntry(entry);
			}
		}
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$closeDeferredEntries(CallbackInfo ci) {
		Object2ObjectOpenHashMap<Object, Object> def = this.vanadium$deferred;
		if (def != null && !def.isEmpty()) {
			for (Object entry : def.values()) {
				vanadium$closeEntry(entry);
			}
			def.clear();
		}
	}

	@Override
	public void vanadium$restoreDeferred() {
		Object2ObjectOpenHashMap<Object, Object> def = this.vanadium$deferred;
		if (def != null && !def.isEmpty()) {
			for (Map.Entry<Object, Object> e : def.entrySet()) {
				Object key = e.getKey();
				Object entry = e.getValue();
				if (this.skippedStagedAllocations.contains(key)) {
					vanadium$closeEntry(entry);
				} else {
					Object prev = this.stagedAllocations.put(key, entry);
					if (prev != null && prev != entry) {
						vanadium$closeEntry(prev);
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
	private void vanadium$uploadInPlace(GpuDevice device, StagingBuffer.Uploader uploader, CallbackInfoReturnable<Boolean> cir) {
		if (this.stagedAllocations.isEmpty() || !VanadiumCommon.config().terrainEngineEnabled) {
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
				uploader.copyTo(entry.buffer(), heap.getVanadiumGpuBuffer(), existing.getOffsetFromHeap());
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
	private Object vanadium$mirrorPut(Map<Object, Object> map, Object key, Object value, Operation<Object> original) {
		Object previous = original.call(map, key, value);
		if (vanadium$slot >= 0 && key instanceof SectionMeshRenderCache cache && value instanceof TlsfAllocator.Allocation allocation) {
			cache.vanadium$setAllocation(vanadium$slot, vanadium$epoch, allocation);
		}
		return previous;
	}

	/**
	 * @author Vanadium
	 * @reason Mirrors {@code allocationMap} removal onto {@link SectionMeshRenderCache} and uses an
	 *         indexed loop over {@link #nodes} instead of allocating an {@code ArrayList$Itr} on
	 *         every freed chunk mesh (~2.1 MB / 6 s in {@code chunk_rebuild_burst}).
	 */
	@Overwrite
	private void freeAllocation(Object key) {
		TlsfAllocator.Allocation allocation = this.allocationMap.remove(key);
		if (vanadium$slot >= 0 && key instanceof SectionMeshRenderCache cache) {
			cache.vanadium$setAllocation(vanadium$slot, vanadium$epoch, null);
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
