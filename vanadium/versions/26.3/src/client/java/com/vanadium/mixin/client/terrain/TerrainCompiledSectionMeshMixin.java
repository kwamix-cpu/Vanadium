package com.vanadium.mixin.client.terrain;

import com.vanadium.core.memory.MemoryPressurePolicy;
import com.vanadium.render.terrain.CompileResultsLayout;
import com.vanadium.render.terrain.CompileResultsSprites;
import com.vanadium.render.terrain.SectionBuildOrder;
import com.vanadium.render.terrain.SectionDrawState;
import com.vanadium.render.terrain.SectionLayout;
import com.vanadium.render.terrain.SectionMeshRenderCache;
import com.vanadium.render.terrain.TerrainTopology;
import com.vanadium.render.terrain.vulkan.VulkanMeshSectionHandle;
import com.vanadium.render.terrain.vulkan.VulkanMeshTerrainEngine;
import com.mojang.blaze3d.vertex.TlsfAllocator;
import java.util.Map;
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

/**
 * 26.3 {@code CompiledSectionMesh} direct draw/allocation cache and {@link SectionDrawState}
 * mirror (26.3 added {@code long compileTaskStartTimeNs} to the constructor).
 */
@Mixin(CompiledSectionMesh.class)
public abstract class TerrainCompiledSectionMeshMixin implements SectionMeshRenderCache, SectionBuildOrder.Tagged {
	@Unique private long vanadium$buildId;

	@Override
	public void vanadium$setBuildId(long id) {
		this.vanadium$buildId = id;
	}

	@Override
	public long vanadium$buildId() {
		return vanadium$buildId;
	}

	@Unique
	private static final int LAYER_COUNT = ChunkSectionLayer.values().length;
	@Unique
	private static final int[] VANADIUM$NO_SPRITES = new int[0];

	@Shadow
	@Final
	private Map<ChunkSectionLayer, SectionMesh.SectionDraw> draws;

	@Unique
	private SectionMesh.SectionDraw @Nullable [] vanadium$draws;
	@Unique
	private TlsfAllocator.Allocation @Nullable [] vanadium$allocations;
	@Unique
	private int vanadium$epoch;
	@Unique
	private @Nullable SectionDrawState vanadium$drawState;
	@Unique
	private int[] vanadium$sprites = VANADIUM$NO_SPRITES;
	@Unique
	private int vanadium$spriteGeneration = -1;
	@Unique
	private boolean vanadium$untrackedSprites;
	@Unique
	private @Nullable SectionLayout vanadium$layout;
	@Unique
	private volatile @Nullable VulkanMeshSectionHandle vanadium$meshHandle;
	@Unique
	private int vanadium$readyMask;
	@Unique
	private boolean vanadium$hasSectionCoords;
	@Unique
	private int vanadium$sectionX;
	@Unique
	private int vanadium$sectionY;
	@Unique
	private int vanadium$sectionZ;
	@Unique
	private boolean vanadium$hasAnimatedSprites;
	@Unique
	private long vanadium$lastSpriteTick = Long.MIN_VALUE / 4;
	@Unique
	private volatile boolean vanadium$closed;
	@Unique
	private boolean vanadium$pendingMeshUpload;
	// Written by the compile worker before the mesh is published, read on the render thread after.
	@Unique
	private volatile int vanadium$meshOnlyMask;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$captureDraws(TranslucencyPointOfView translucencyPointOfView, SectionCompiler.Results results,
									   long compileTaskStartTimeNs, CallbackInfo ci) {
		if (!draws.isEmpty()) {
			SectionMesh.SectionDraw[] flat = new SectionMesh.SectionDraw[LAYER_COUNT];
			for (Map.Entry<ChunkSectionLayer, SectionMesh.SectionDraw> e : draws.entrySet()) {
				flat[e.getKey().ordinal()] = e.getValue();
			}
			vanadium$draws = flat;
		}
		if ((Object) results instanceof CompileResultsSprites sprites) {
			vanadium$sprites = sprites.vanadium$animatedSprites();
			vanadium$hasAnimatedSprites = vanadium$sprites.length != 0;
			vanadium$spriteGeneration = sprites.vanadium$spriteGeneration();
			vanadium$untrackedSprites = sprites.vanadium$untrackedSprites();
		}
		if ((Object) results instanceof CompileResultsLayout layout) {
			SectionLayout sl = layout.vanadium$layout();
			vanadium$layout = sl;
			if (sl != null) {
				vanadium$hasSectionCoords = true;
				vanadium$sectionX = sl.sectionX;
				vanadium$sectionY = sl.sectionY;
				vanadium$sectionZ = sl.sectionZ;
			}
		}
	}

	@Override
	public @Nullable SectionLayout vanadium$layout() {
		return vanadium$layout;
	}

	@Override
	public @Nullable VulkanMeshSectionHandle vanadium$meshHandle() {
		return vanadium$meshHandle;
	}

	@Override
	public void vanadium$setMeshHandle(@Nullable VulkanMeshSectionHandle handle) {
		synchronized (this) {
			if (!vanadium$closed) {
				this.vanadium$meshHandle = handle;
				return;
			}
		}
		VulkanMeshTerrainEngine.get().releaseSection(handle);
	}

	@Override
	public boolean vanadium$isClosed() {
		return vanadium$closed;
	}

	@Override
	public int vanadium$meshOnlyMask() {
		return vanadium$meshOnlyMask;
	}

	@Override
	public void vanadium$addMeshOnlyLayers(int mask) {
		vanadium$meshOnlyMask |= mask;
	}

	@Override
	public boolean vanadium$isPendingMeshUpload() {
		return vanadium$pendingMeshUpload;
	}

	@Override
	public void vanadium$setPendingMeshUpload(boolean pending) {
		this.vanadium$pendingMeshUpload = pending;
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$dropDraws(CallbackInfo ci) {
		VulkanMeshSectionHandle meshHandle;
		synchronized (this) {
			vanadium$closed = true;
			meshHandle = vanadium$meshHandle;
			vanadium$meshHandle = null;
		}
		VulkanMeshTerrainEngine.get().releaseSection(meshHandle);
		boolean drawable = vanadium$draws != null;
		SectionLayout layout = vanadium$layout;
		if (layout != null) {
			long freed = layout.releaseCpuMeshlets();
			if (freed > 0L) {
				MemoryPressurePolicy.recordHeapReclaimed(freed);
			}
		}
		vanadium$draws = null;
		vanadium$readyMask = 0;
		SectionDrawState state = vanadium$drawState;
		if (state != null) {
			state.clear();
		}
		if (drawable) {
			TerrainTopology.bumpTopology();
		}
	}

	@Override
	public TlsfAllocator.@Nullable Allocation vanadium$allocation(int slot, int epoch) {
		TlsfAllocator.Allocation[] allocations = vanadium$allocations;
		return allocations != null && epoch == vanadium$epoch ? allocations[slot] : null;
	}

	@Override
	public void vanadium$setAllocation(int slot, int epoch, TlsfAllocator.@Nullable Allocation allocation) {
		TlsfAllocator.Allocation[] allocations = vanadium$allocations;
		if (allocations == null || epoch != vanadium$epoch) {
			if (allocation == null) {
				return;
			}
			allocations = new TlsfAllocator.Allocation[SLOT_COUNT];
			vanadium$allocations = allocations;
			vanadium$epoch = epoch;
			vanadium$drawState = new SectionDrawState(epoch);
		}
		allocations[slot] = allocation;
		int layer = slot >> 1;
		int previousMask = vanadium$readyMask;
		vanadium$drawState.refresh(layer, vanadium$draw(layer), vanadium$layout,
			allocations[SectionMeshRenderCache.vertexSlot(layer)], allocations[SectionMeshRenderCache.indexSlot(layer)]);
		vanadium$readyMask = vanadium$drawState.readyMask;
		TerrainTopology.allocationChanged((slot & 1) == 1 && layer == ChunkSectionLayer.TRANSLUCENT.ordinal(),
			previousMask, vanadium$readyMask);
	}

	@Override
	public @Nullable SectionDrawState vanadium$drawState(int epoch) {
		SectionDrawState state = vanadium$drawState;
		return state != null && state.epoch == epoch ? state : null;
	}

	@Override
	public int vanadium$readyMask(int epoch) {
		return epoch == vanadium$epoch ? vanadium$readyMask : 0;
	}

	@Override
	public boolean vanadium$hasSectionCoords() {
		return vanadium$hasSectionCoords;
	}

	@Override
	public int vanadium$sectionX() {
		return vanadium$sectionX;
	}

	@Override
	public int vanadium$sectionY() {
		return vanadium$sectionY;
	}

	@Override
	public int vanadium$sectionZ() {
		return vanadium$sectionZ;
	}

	@Override
	public boolean vanadium$needsSpriteStamp(int spriteGeneration) {
		return vanadium$hasAnimatedSprites || vanadium$untrackedSprites || vanadium$spriteGeneration != spriteGeneration;
	}

	@Override
	public long vanadium$lastSpriteTick() {
		return vanadium$lastSpriteTick;
	}

	@Override
	public void vanadium$setLastSpriteTick(long tick) {
		this.vanadium$lastSpriteTick = tick;
	}

	@Override
	public SectionMesh.@Nullable SectionDraw vanadium$draw(int layerOrdinal) {
		SectionMesh.SectionDraw[] flat = vanadium$draws;
		return flat != null ? flat[layerOrdinal] : null;
	}

	@Override
	public boolean vanadium$hasDraws() {
		return vanadium$draws != null;
	}

	@Override
	public int[] vanadium$animatedSprites() {
		return vanadium$sprites;
	}

	@Override
	public int vanadium$spriteGeneration() {
		return vanadium$spriteGeneration;
	}

	@Override
	public boolean vanadium$untrackedSprites() {
		return vanadium$untrackedSprites;
	}
}
