package com.gauntlet.mixin.client.fastwrite;

import com.gauntlet.render.fastwrite.FastBufferState;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BufferBuilder.class)
public interface BufferBuilderAccess extends FastBufferState {
	@Accessor("buffer") ByteBufferBuilder gauntlet$buffer();
	@Accessor("vertexSize") int gauntlet$vertexSize();
	@Accessor("initialElementsToFill") int gauntlet$initialElementsToFill();
	@Accessor("elements") VertexFormatElement[] gauntlet$elements();
	@Accessor("building") boolean gauntlet$isBuilding();
	@Accessor("elementsToFill") int gauntlet$elementsToFill();
	@Accessor("elementsToFill") void gauntlet$elementsToFill(int mask);
	@Accessor("vertices") int gauntlet$vertices();
	@Accessor("vertices") void gauntlet$vertices(int count);
	@Accessor("vertexPointer") void gauntlet$vertexPointer(long pointer);
}
