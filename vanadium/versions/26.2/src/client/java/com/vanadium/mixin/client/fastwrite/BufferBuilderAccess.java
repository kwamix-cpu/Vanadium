package com.vanadium.mixin.client.fastwrite;

import com.vanadium.render.fastwrite.FastBufferState;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BufferBuilder.class)
public interface BufferBuilderAccess extends FastBufferState {
	@Accessor("buffer") ByteBufferBuilder vanadium$buffer();
	@Accessor("vertexSize") int vanadium$vertexSize();
	@Accessor("initialElementsToFill") int vanadium$initialElementsToFill();
	@Accessor("elements") VertexFormatElement[] vanadium$elements();
	@Accessor("building") boolean vanadium$isBuilding();
	@Accessor("elementsToFill") int vanadium$elementsToFill();
	@Accessor("elementsToFill") void vanadium$elementsToFill(int mask);
	@Accessor("vertices") int vanadium$vertices();
	@Accessor("vertices") void vanadium$vertices(int count);
	@Accessor("vertexPointer") void vanadium$vertexPointer(long pointer);
}
