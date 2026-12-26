package com.gauntlet.mixin.client.terrain;

import com.gauntlet.core.memory.MemoryPressurePolicy;
import com.gauntlet.render.terrain.CompileResultsLayout;
import com.gauntlet.render.terrain.CompileResultsSprites;
import com.gauntlet.render.terrain.SectionBuildOrder;
import com.gauntlet.render.terrain.SectionDrawState;
import com.gauntlet.render.terrain.SectionLayout;
import com.gauntlet.render.terrain.SectionMeshRenderCache;
import com.gauntlet.render.terrain.TerrainTopology;
import com.gauntlet.render.terrain.vulkan.VulkanMeshSectionHandle;
import com.gauntlet.render.terrain.vulkan.VulkanMeshTerrainEngine;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.vertex.TlsfAllocator;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Gives every compiled section mesh direct, ordinal-indexed fields for its draws and GPU
 * allocations so the chunk batcher never touches {@code EnumMap}/{@code HashMap} lookups,
 * plus a {@link SectionDrawState} recomputed on every mirrored allocation change, so the
 * regional batcher reads ready-made draw parameters. Arrays are created lazily so meshes
 * without geometry stay as small as vanilla's.
 */
@Mixin(CompiledSectionMesh.class)
public abstract class TerrainCompiledSectionMeshMixin implements SectionMeshRenderCache, SectionBuildOrder.Tagged {
	@Unique private long gauntlet$buildId;

	@Override
	public void gauntlet$setBuildId(long id) {
		this.gauntlet$buildId = id;
	}

	@Override
	public long gauntlet$buildId() {
		return gauntlet$buildId;
	}

	@Unique
	private static final int LAYER_COUNT = ChunkSectionLayer.values().length;
	@Unique
	private static final int[] GAUNTLET$NO_SPRITES = new int[0];

	@Shadow
	@Final
	private Map<ChunkSectionLayer, SectionMesh.SectionDraw> draws;

	@Unique
	private SectionMesh.SectionDraw @Nullable [] gauntlet$draws;
	@Unique
	private TlsfAllocator.Allocation @Nullable [] gauntlet$allocations;
	@Unique
	private int gauntlet$epoch;
	@Unique
	private @Nullable SectionDrawState gauntlet$drawState;
	@Unique
	private RenderPass.Draw<GpuBufferSlice[]> @Nullable [] gauntlet$drawCache;
	@Unique
	private int @Nullable [] gauntlet$drawCacheUbo;
	@Unique
	private TlsfAllocator.Allocation @Nullable [] gauntlet$drawCacheAlloc;
	@Unique
	private DynamicUniforms.@Nullable ChunkSectionInfo gauntlet$info;
	@Unique
	private int[] gauntlet$sprites = GAUNTLET$NO_SPRITES;
	@Unique
	private int gauntlet$spriteGeneration = -1;
	@Unique
	private boolean gauntlet$untrackedSprites;
	@Unique
	private @Nullable SectionLayout gauntlet$layout;
	@Unique
	private volatile @Nullable VulkanMeshSectionHandle gauntlet$meshHandle;
	@Unique
	private int gauntlet$readyMask;
	@Unique
	private boolean gauntlet$hasSectionCoords;
	@Unique
	private int gauntlet$sectionX;
	@Unique
	private int gauntlet$sectionY;
	@Unique
	private int gauntlet$sectionZ;
	@Unique
	private boolean gauntlet$hasAnimatedSprites;
	@Unique
	private long gauntlet$lastSpriteTick = Long.MIN_VALUE / 4;
	@Unique
	private volatile boolean gauntlet$closed;
	@Unique
	private boolean gauntlet$pendingMeshUpload;
	// Written by the compile worker before the mesh is published, read on the render thread after.
	@Unique
	private volatile int gauntlet$meshOnlyMask;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void gauntlet$captureDraws(TranslucencyPointOfView translucencyPointOfView, SectionCompiler.Results results, CallbackInfo ci) {
		if (!draws.isEmpty()) {
			SectionMesh.SectionDraw[] flat = new SectionMesh.SectionDraw[LAYER_COUNT];
			for (Map.Entry<ChunkSectionLayer, SectionMesh.SectionDraw> e : draws.entrySet()) {
				flat[e.getKey().ordinal()] = e.getValue();
			}
			gauntlet$draws = flat;
		}
		if ((Object) results instanceof CompileResultsSprites sprites) {
			gauntlet$sprites = sprites.gauntlet$animatedSprites();
			gauntlet$hasAnimatedSprites = gauntlet$sprites.length != 0;
			gauntlet$spriteGeneration = sprites.gauntlet$spriteGeneration();
			gauntlet$untrackedSprites = sprites.gauntlet$untrackedSprites();
		}
		if ((Object) results instanceof CompileResultsLayout layout) {
			SectionLayout sl = layout.gauntlet$layout();
			gauntlet$layout = sl;
			if (sl != null) {
				gauntlet$hasSectionCoords = true;
				gauntlet$sectionX = sl.sectionX;
				gauntlet$sectionY = sl.sectionY;
				gauntlet$sectionZ = sl.sectionZ;
			}
		}
	}

	@Override
	public @Nullable SectionLayout gauntlet$layout() {
		return gauntlet$layout;
	}

	@Override
	public @Nullable VulkanMeshSectionHandle gauntlet$meshHandle() {
		return gauntlet$meshHandle;
	}

	@Override
	public void gauntlet$setMeshHandle(@Nullable VulkanMeshSectionHandle handle) {
		synchronized (this) {
			if (!gauntlet$closed) {
				this.gauntlet$meshHandle = handle;
				return;
			}
		}
		VulkanMeshTerrainEngine.get().releaseSection(handle);
	}

	@Override
	public boolean gauntlet$isClosed() {
		return gauntlet$closed;
	}

	@Override
	public int gauntlet$meshOnlyMask() {
		return gauntlet$meshOnlyMask;
	}

	@Override
	public void gauntlet$addMeshOnlyLayers(int mask) {
		gauntlet$meshOnlyMask |= mask;
	}

	@Override
	public boolean gauntlet$isPendingMeshUpload() {
		return gauntlet$pendingMeshUpload;
	}

	@Override
	public void gauntlet$setPendingMeshUpload(boolean pending) {
		this.gauntlet$pendingMeshUpload = pending;
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void gauntlet$dropDraws(CallbackInfo ci) {
		VulkanMeshSectionHandle meshHandle;
		synchronized (this) {
			gauntlet$closed = true;
			meshHandle = gauntlet$meshHandle;
			gauntlet$meshHandle = null;
		}
		VulkanMeshTerrainEngine.get().releaseSection(meshHandle);
		boolean drawable = gauntlet$draws != null;
		SectionLayout layout = gauntlet$layout;
		if (layout != null) {
			long freed = layout.releaseCpuMeshlets();
			if (freed > 0L) {
				MemoryPressurePolicy.recordHeapReclaimed(freed);
			}
		}
		gauntlet$draws = null;
		gauntlet$readyMask = 0;
		SectionDrawState state = gauntlet$drawState;
		if (state != null) {
			state.clear();
		}
		gauntlet$drawCache = null;
		gauntlet$drawCacheUbo = null;
		gauntlet$drawCacheAlloc = null;
		gauntlet$info = null;
		if (drawable) {
			TerrainTopology.bumpTopology();
		}
	}

	@Override
	public TlsfAllocator.@Nullable Allocation gauntlet$allocation(int slot, int epoch) {
		TlsfAllocator.Allocation[] allocations = gauntlet$allocations;
		return allocations != null && epoch == gauntlet$epoch ? allocations[slot] : null;
	}

	@Override
	public void gauntlet$setAllocation(int slot, int epoch, TlsfAllocator.@Nullable Allocation allocation) {
		TlsfAllocator.Allocation[] allocations = gauntlet$allocations;
		if (allocations == null || epoch != gauntlet$epoch) {
			if (allocation == null) {
				return;
			}
			allocations = new TlsfAllocator.Allocation[SLOT_COUNT];
			gauntlet$allocations = allocations;
			gauntlet$epoch = epoch;
			gauntlet$drawState = new SectionDrawState(epoch);
		}
		allocations[slot] = allocation;
		int layer = slot >> 1;
		int previousMask = gauntlet$readyMask;
		gauntlet$drawState.refresh(layer, gauntlet$draw(layer), gauntlet$layout,
			allocations[SectionMeshRenderCache.vertexSlot(layer)], allocations[SectionMeshRenderCache.indexSlot(layer)]);
		gauntlet$readyMask = gauntlet$drawState.readyMask;
		TerrainTopology.allocationChanged((slot & 1) == 1 && layer == ChunkSectionLayer.TRANSLUCENT.ordinal(),
			previousMask, gauntlet$readyMask);
	}

	@Override
	public @Nullable SectionDrawState gauntlet$drawState(int epoch) {
		SectionDrawState state = gauntlet$drawState;
		return state != null && state.epoch == epoch ? state : null;
	}

	@Override
	public int gauntlet$readyMask(int epoch) {
		return epoch == gauntlet$epoch ? gauntlet$readyMask : 0;
	}

	@Override
	public boolean gauntlet$hasSectionCoords() {
		return gauntlet$hasSectionCoords;
	}

	@Override
	public int gauntlet$sectionX() {
		return gauntlet$sectionX;
	}

	@Override
	public int gauntlet$sectionY() {
		return gauntlet$sectionY;
	}

	@Override
	public int gauntlet$sectionZ() {
		return gauntlet$sectionZ;
	}

	@Override
	public boolean gauntlet$needsSpriteStamp(int spriteGeneration) {
		return gauntlet$hasAnimatedSprites || gauntlet$untrackedSprites || gauntlet$spriteGeneration != spriteGeneration;
	}

	@Override
	public SectionMesh.@Nullable SectionDraw gauntlet$draw(int layerOrdinal) {
		SectionMesh.SectionDraw[] flat = gauntlet$draws;
		return flat != null ? flat[layerOrdinal] : null;
	}

	@Override
	public boolean gauntlet$hasDraws() {
		return gauntlet$draws != null;
	}

	@Override
	public RenderPass.@Nullable Draw<GpuBufferSlice[]> gauntlet$cachedDraw(int layerOrdinal, int uboIndex,
		TlsfAllocator.Allocation vertex, TlsfAllocator.@Nullable Allocation index) {
		RenderPass.Draw<GpuBufferSlice[]>[] cache = gauntlet$drawCache;
		if (cache == null) {
			return null;
		}
		int[] ubo = gauntlet$drawCacheUbo;
		TlsfAllocator.Allocation[] alloc = gauntlet$drawCacheAlloc;
		int a = layerOrdinal << 1;
		if (ubo[layerOrdinal] != uboIndex || alloc[a] != vertex || alloc[a + 1] != index) {
			return null;
		}
		return cache[layerOrdinal];
	}

	@Override
	@SuppressWarnings("unchecked")
	public void gauntlet$cacheDraw(int layerOrdinal, int uboIndex, TlsfAllocator.Allocation vertex,
		TlsfAllocator.@Nullable Allocation index, RenderPass.Draw<GpuBufferSlice[]> draw) {
		if (gauntlet$drawCache == null) {
			gauntlet$drawCache = new RenderPass.Draw[LAYER_COUNT];
			gauntlet$drawCacheUbo = new int[LAYER_COUNT];
			gauntlet$drawCacheAlloc = new TlsfAllocator.Allocation[SLOT_COUNT];
		}
		int a = layerOrdinal << 1;
		gauntlet$drawCache[layerOrdinal] = draw;
		gauntlet$drawCacheUbo[layerOrdinal] = uboIndex;
		gauntlet$drawCacheAlloc[a] = vertex;
		gauntlet$drawCacheAlloc[a + 1] = index;
	}

	@Override
	public DynamicUniforms.@Nullable ChunkSectionInfo gauntlet$cachedInfo() {
		return gauntlet$info;
	}

	@Override
	public void gauntlet$cacheInfo(DynamicUniforms.ChunkSectionInfo info) {
		gauntlet$info = info;
	}

	@Override
	public int[] gauntlet$animatedSprites() {
		return gauntlet$sprites;
	}

	@Override
	public int gauntlet$spriteGeneration() {
		return gauntlet$spriteGeneration;
	}

	@Override
	public boolean gauntlet$untrackedSprites() {
		return gauntlet$untrackedSprites;
	}

	@Override
	public long gauntlet$lastSpriteTick() {
		return gauntlet$lastSpriteTick;
	}

	@Override
	public void gauntlet$setLastSpriteTick(long tick) {
		gauntlet$lastSpriteTick = tick;
	}
}
