package com.vanadium.render.terrain;

/**
 * Per-frame upload pacing seam for {@code UberGpuBuffer}, allowing
 * {@code SectionRenderDispatcher.uploadTerrainBuffersToGpu()} to defer overflow staged meshes
 * atomically across matching {@code vertexBuffer}/{@code indexBuffer} pairs without freeing
 * previously drawable allocations early.
 */
public interface UberGpuBufferBudgetControl {
	int vanadium$stagedCount();

	boolean vanadium$hasSkippedStaged();

	void vanadium$collectStaged(TerrainUploadQueue queue, int layerBit);

	void vanadium$deferUnselected(TerrainUploadQueue queue);

	void vanadium$restoreDeferred();
}
