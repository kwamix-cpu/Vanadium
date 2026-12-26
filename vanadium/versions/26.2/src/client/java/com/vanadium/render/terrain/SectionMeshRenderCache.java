package com.vanadium.render.terrain;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.vertex.TlsfAllocator;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.chunk.SectionMesh;
import org.jspecify.annotations.Nullable;

/**
 * Duck interface mixed into {@code CompiledSectionMesh}. Holds direct references that
 * replace the per-frame {@code HashMap} lookups vanilla performs through
 * {@code UberGpuBuffer.getAllocation} and {@code SectionRenderDispatcher.getRenderSectionSlice},
 * plus per-mesh caches the batcher reuses while a section's draw state is unchanged.
 *
 * <p>Allocation slots are indexed {@code layer.ordinal() * 2} (vertex) and
 * {@code layer.ordinal() * 2 + 1} (index). They are written under the dispatcher's copy
 * lock by the {@code UberGpuBuffer} mirror hooks and read under the same lock.
 */
public interface SectionMeshRenderCache {
	int SLOT_COUNT = 6;

	static int vertexSlot(int layerOrdinal) {
		return layerOrdinal << 1;
	}

	static int indexSlot(int layerOrdinal) {
		return (layerOrdinal << 1) | 1;
	}

	/** Allocation in {@code slot}, or null when absent or owned by another dispatcher epoch. */
	TlsfAllocator.@Nullable Allocation vanadium$allocation(int slot, int epoch);

	/**
	 * Mirrors an allocation change and recomputes the affected layer of
	 * {@link #vanadium$drawState}. Also bumps {@link TerrainTopology#topology()}.
	 */
	void vanadium$setAllocation(int slot, int epoch, TlsfAllocator.@Nullable Allocation allocation);

	/** Precomputed draw parameters for {@code epoch}, or null when nothing was uploaded for it. */
	@Nullable SectionDrawState vanadium$drawState(int epoch);

	/** Cached ready-layer bitmask for {@code epoch} (0 when absent) without chasing {@code SectionDrawState}. */
	int vanadium$readyMask(int epoch);

	/** True when {@code vanadium$sectionX/Y/Z} hold valid section coordinates from layout. */
	boolean vanadium$hasSectionCoords();

	int vanadium$sectionX();

	int vanadium$sectionY();

	int vanadium$sectionZ();

	/** True when animated sprites on this mesh must be stamped for {@code spriteGeneration}. */
	boolean vanadium$needsSpriteStamp(int spriteGeneration);

	/** Atlas generation and tick of this mesh's last visibility stamp. */
	long vanadium$lastSpriteTick();

	void vanadium$setLastSpriteTick(long tick);

	/** Vanilla {@code getSectionDraw(layer)} without the {@code EnumMap} lookup. */
	SectionMesh.@Nullable SectionDraw vanadium$draw(int layerOrdinal);

	boolean vanadium$hasDraws();

	RenderPass.@Nullable Draw<GpuBufferSlice[]> vanadium$cachedDraw(int layerOrdinal, int uboIndex,
		TlsfAllocator.Allocation vertex, TlsfAllocator.@Nullable Allocation index);

	void vanadium$cacheDraw(int layerOrdinal, int uboIndex, TlsfAllocator.Allocation vertex,
		TlsfAllocator.@Nullable Allocation index, RenderPass.Draw<GpuBufferSlice[]> draw);

	DynamicUniforms.@Nullable ChunkSectionInfo vanadium$cachedInfo();

	void vanadium$cacheInfo(DynamicUniforms.ChunkSectionInfo info);

	/** Vertex layout this mesh was baked with, or null for vanilla section-local layout. */
	@Nullable SectionLayout vanadium$layout();

	/** Optional GPU meshlet arena handle when rendered via Vulkan {@code VK_EXT_mesh_shader}. */
	com.vanadium.render.terrain.vulkan.@Nullable VulkanMeshSectionHandle vanadium$meshHandle();

	void vanadium$setMeshHandle(com.vanadium.render.terrain.vulkan.@Nullable VulkanMeshSectionHandle handle);

	/**
	 * SOLID/CUTOUT bits ({@code 1 << ordinal}) of layers kept only as meshlets, with no vanilla
	 * vertex allocation. Those layers draw through the mesh engine or not at all.
	 */
	int vanadium$meshOnlyMask();

	/** Compile worker: the layer skipped vanilla's upload. */
	void vanadium$addMeshOnlyLayers(int mask);

	/** True once {@code CompiledSectionMesh.close()} has been invoked (prevents post-close VRAM uploads). */
	boolean vanadium$isClosed();

	/** True while this section is queued in {@link ChunkRenderBatcher}'s pending Vulkan upload queue. */
	boolean vanadium$isPendingMeshUpload();

	void vanadium$setPendingMeshUpload(boolean pending);

	/** Animated block-atlas sprite ids referenced by this mesh's block models. */
	int[] vanadium$animatedSprites();

	/** {@link VisibleSpriteTracker} generation the ids belong to, or -1 when never recorded. */
	int vanadium$spriteGeneration();

	/** True when the mesh contains models whose sprites could not be enumerated. */
	boolean vanadium$untrackedSprites();
}
