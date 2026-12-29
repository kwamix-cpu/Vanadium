package com.vanadium.mixin.client.fastwrite;

import com.vanadium.render.fastwrite.VertexRun;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(BufferBuilder.class)
abstract class VertexRunBufferMixin implements VertexRun {
	@Unique private static final int VANADIUM$MAX_VERTICES = 16777215;

	@Shadow @Final private ByteBufferBuilder buffer;
	@Shadow @Final private VertexFormat.Mode mode;
	@Shadow @Final private int vertexSize;
	@Shadow @Final private int initialElementsToFill;
	@Shadow @Final private int[] offsetsByElement;
	@Shadow private long vertexPointer;
	@Shadow private int vertices;
	@Shadow private int elementsToFill;
	@Shadow private boolean building;

	@Unique private @Nullable Layout vanadium$layout;
	@Unique private boolean vanadium$layoutKnown;

	@Override
	public @Nullable Layout vanadium$layout(int count) {
		if (!this.building || this.elementsToFill != 0 || this.vertices > VANADIUM$MAX_VERTICES - count) return null;
		if (!this.vanadium$layoutKnown) {
			this.vanadium$layoutKnown = true;
			this.vanadium$layout = this.vanadium$findLayout();
		}
		return this.vanadium$layout;
	}

	@Unique
	private @Nullable Layout vanadium$findLayout() {
		int known = VertexFormatElement.COLOR.mask() | VertexFormatElement.UV0.mask() | VertexFormatElement.UV1.mask()
			| VertexFormatElement.UV2.mask() | VertexFormatElement.NORMAL.mask();
		// Lines get every vertex twice, which only the game's own method does.
		if (this.mode != VertexFormat.Mode.QUADS || (this.initialElementsToFill & ~known) != 0
				|| this.offsetsByElement[VertexFormatElement.POSITION.id()] != 0) {
			return null;
		}
		return new Layout(this.vertexSize, this.vanadium$offset(VertexFormatElement.COLOR), this.vanadium$offset(VertexFormatElement.UV0),
			this.vanadium$offset(VertexFormatElement.UV1), this.vanadium$offset(VertexFormatElement.UV2),
			this.vanadium$offset(VertexFormatElement.NORMAL));
	}

	@Unique
	private int vanadium$offset(VertexFormatElement element) {
		return (this.initialElementsToFill & element.mask()) == 0 ? -1 : this.offsetsByElement[element.id()];
	}

	@Override
	public long vanadium$reserveVertices(int count) {
		long first = this.buffer.reserve(count * this.vertexSize);
		this.vertices += count;
		this.vertexPointer = first + (long) (count - 1) * this.vertexSize;
		return first;
	}
}
