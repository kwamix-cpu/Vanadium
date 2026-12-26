package com.gauntlet.render.backend;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;

/** Direct zero-alloc append hook on {@code StagedVertexBuffer$Draw}, bypassing {@code MeshData}. */
public interface StagedDrawDirectAppend {
	void gauntlet$appendDirect(ByteBufferBuilder.Result slice, int sliceSize, int vertexCount, int indexCount);
}
