package com.vanadium.render.fastwrite;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormatElement;

public interface FastBufferState {
	ByteBufferBuilder vanadium$buffer();
	int vanadium$vertexSize();
	int vanadium$initialElementsToFill();
	VertexFormatElement[] vanadium$elements();
	boolean vanadium$isBuilding();
	int vanadium$elementsToFill();
	void vanadium$elementsToFill(int mask);
	int vanadium$vertices();
	void vanadium$vertices(int count);
	void vanadium$vertexPointer(long pointer);

	interface Storage {
		void vanadium$checkOpen();
		long vanadium$fastReserve(int bytes);
	}
}
