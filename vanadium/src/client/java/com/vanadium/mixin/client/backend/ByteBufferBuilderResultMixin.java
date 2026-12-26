package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.ByteBufferBuilderResultAccess;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ByteBufferBuilder.Result.class)
abstract class ByteBufferBuilderResultMixin implements ByteBufferBuilderResultAccess {
	@Shadow @Final @Mutable private long offset;
	@Shadow @Final @Mutable private int size;
	@Shadow @Final @Mutable private int generation;
	@Shadow private boolean closed;
	@Shadow @Final ByteBufferBuilder this$0;

	@Unique private boolean vanadium$stagedOwned;

	@Override
	public int vanadium$validatedSize() {
		if (!((ByteBufferBuilderValidInvoker) (Object) this$0).vanadium$isValid(this.generation)) {
			throw new IllegalStateException("Buffer is no longer valid");
		}
		return this.size;
	}

	@Override
	public long vanadium$validatedAddress() {
		ByteBufferBuilderValidInvoker builder = (ByteBufferBuilderValidInvoker) (Object) this$0;
		if (!builder.vanadium$isValid(this.generation)) {
			throw new IllegalStateException("Buffer is no longer valid");
		}
		long base = builder.vanadium$pointer();
		if (base == 0L) {
			throw new IllegalStateException("Buffer is no longer valid");
		}
		return base + this.offset;
	}

	@Override
	public ByteBufferBuilder vanadium$owner() {
		return this.this$0;
	}

	@Override
	public boolean vanadium$isStagedOwned() {
		return this.vanadium$stagedOwned;
	}

	@Override
	public void vanadium$markStagedOwned() {
		this.vanadium$stagedOwned = true;
	}

	@Override
	public void vanadium$reinit(long offset, int size, int generation) {
		this.offset = offset;
		this.size = size;
		this.generation = generation;
		this.closed = false;
	}
}
