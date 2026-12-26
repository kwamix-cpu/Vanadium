package com.gauntlet.render.terrain;

/**
 * Per-frame upload pacing seam for {@code UberGpuBuffer}, allowing
 * {@code SectionRenderDispatcher.uploadTerrainBuffersToGpu()} to defer overflow staged meshes
 * atomically across matching {@code vertexBuffer}/{@code indexBuffer} pairs without freeing
 * previously drawable allocations early.
 */
public interface UberGpuBufferBudgetControl {
	int gauntlet$stagedCount();

	boolean gauntlet$hasSkippedStaged();

	void gauntlet$collectStaged(TerrainUploadQueue queue, int layerBit);

	void gauntlet$deferUnselected(TerrainUploadQueue queue);

	void gauntlet$restoreDeferred();
}
