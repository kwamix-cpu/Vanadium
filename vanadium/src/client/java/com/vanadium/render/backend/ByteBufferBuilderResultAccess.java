package com.vanadium.render.backend;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;

/**
 * Validates {@code ByteBufferBuilder$Result} generation parity with {@code byteBuffer()},
 * exposes its byte length and native address without constructing a transient
 * {@code DirectByteBuffer} view, and supports safe per-builder pooling strictly for slices
 * owned internally by {@code StagedVertexBuffer}.
 */
public interface ByteBufferBuilderResultAccess {
	int vanadium$validatedSize();

	long vanadium$validatedAddress();

	ByteBufferBuilder vanadium$owner();

	boolean vanadium$isStagedOwned();

	void vanadium$markStagedOwned();

	void vanadium$reinit(long offset, int size, int generation);
}
