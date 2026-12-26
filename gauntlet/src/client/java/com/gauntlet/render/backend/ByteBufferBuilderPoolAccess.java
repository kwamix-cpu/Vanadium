package com.gauntlet.render.backend;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;

/**
 * Per-builder render-thread pool for {@code ByteBufferBuilder$Result} instances owned strictly
 * inside {@code StagedVertexBuffer} (never exposed to external callers).
 */
public interface ByteBufferBuilderPoolAccess {
	ByteBufferBuilder.Result gauntlet$buildStagedResult();

	void gauntlet$recycleStagedResult(ByteBufferBuilder.Result result);
}
