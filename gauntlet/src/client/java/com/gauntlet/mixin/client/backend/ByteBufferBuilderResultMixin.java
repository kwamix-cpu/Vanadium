package com.gauntlet.mixin.client.backend;

import com.gauntlet.render.backend.ByteBufferBuilderResultAccess;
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

	@Unique private boolean gauntlet$stagedOwned;

	@Override
	public int gauntlet$validatedSize() {
		if (!((ByteBufferBuilderValidInvoker) (Object) this$0).gauntlet$isValid(this.generation)) {
			throw new IllegalStateException("Buffer is no longer valid");
		}
		return this.size;
	}

	@Override
	public long gauntlet$validatedAddress() {
		ByteBufferBuilderValidInvoker builder = (ByteBufferBuilderValidInvoker) (Object) this$0;
		if (!builder.gauntlet$isValid(this.generation)) {
			throw new IllegalStateException("Buffer is no longer valid");
		}
		long base = builder.gauntlet$pointer();
		if (base == 0L) {
			throw new IllegalStateException("Buffer is no longer valid");
		}
		return base + this.offset;
	}

	@Override
	public ByteBufferBuilder gauntlet$owner() {
		return this.this$0;
	}

	@Override
	public boolean gauntlet$isStagedOwned() {
		return this.gauntlet$stagedOwned;
	}

	@Override
	public void gauntlet$markStagedOwned() {
		this.gauntlet$stagedOwned = true;
	}

	@Override
	public void gauntlet$reinit(long offset, int size, int generation) {
		this.offset = offset;
		this.size = size;
		this.generation = generation;
		this.closed = false;
	}
}
