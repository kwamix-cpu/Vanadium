package com.vanadium.mixin.client.fastwrite;

import com.vanadium.render.fastwrite.FastBufferState;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = ByteBufferBuilder.class, priority = 500)
public abstract class ByteBufferBuilderAccess implements FastBufferState.Storage {
	@Shadow private long pointer;
	@Shadow private long capacity;
	@Shadow private long writeOffset;

	@Shadow protected abstract void checkOpen();
	@Shadow private void ensureCapacity(long requiredCapacity) {}

	/**
	 * @author Vanadium
	 * @reason Inlined fast path for {@link ByteBufferBuilder#reserve(int)} without MixinExtras
	 *         {@code @WrapMethod} {@code Operation} closure allocations on every vertex reserve.
	 */
	@Overwrite
	public long reserve(int bytes) {
		long ptr = this.pointer;
		long off = this.writeOffset;
		long next = off + bytes;
		if (ptr != 0L && bytes >= 0 && next <= this.capacity) {
			this.writeOffset = next;
			return ptr + off;
		}
		long exactNext = Math.addExact(off, (long) bytes);
		this.ensureCapacity(exactNext);
		this.writeOffset = exactNext;
		return Math.addExact(this.pointer, off);
	}

	@Override
	public void vanadium$checkOpen() {
		this.checkOpen();
	}

	@Override
	public long vanadium$fastReserve(int bytes) {
		long ptr = this.pointer;
		long off = this.writeOffset;
		long next = off + bytes;
		if (ptr != 0L && bytes >= 0 && next <= this.capacity) {
			this.writeOffset = next;
			return ptr + off;
		}
		this.checkOpen();
		return this.reserve(bytes);
	}
}
