package com.gauntlet.render.fastwrite;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormatElement;

public interface FastBufferState {
	ByteBufferBuilder gauntlet$buffer();
	int gauntlet$vertexSize();
	int gauntlet$initialElementsToFill();
	VertexFormatElement[] gauntlet$elements();
	boolean gauntlet$isBuilding();
	int gauntlet$elementsToFill();
	void gauntlet$elementsToFill(int mask);
	int gauntlet$vertices();
	void gauntlet$vertices(int count);
	void gauntlet$vertexPointer(long pointer);

	interface Storage {
		void gauntlet$checkOpen();
		long gauntlet$fastReserve(int bytes);
	}
}
