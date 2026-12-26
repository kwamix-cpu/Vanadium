package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.ByteBufferBuilderPoolAccess;
import com.vanadium.render.backend.ByteBufferBuilderResultAccess;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import java.util.Arrays;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Per-{@link ByteBufferBuilder} pool of up to 256 {@link ByteBufferBuilder.Result} slices used
 * strictly by {@code StagedVertexBuffer.finishLastVertexBuilder()} on the render thread. External
 * {@link ByteBufferBuilder#build()} callers are never pooled or aliased.
 */
@Mixin(ByteBufferBuilder.class)
abstract class ByteBufferBuilderResultPoolMixin implements ByteBufferBuilderPoolAccess {
	@Unique private static final int VANADIUM$MAX_POOLED_RESULTS = 256;

	@Shadow private long pointer;
	@Shadow private long writeOffset;
	@Shadow private long nextResultOffset;
	@Shadow private int resultCount;
	@Shadow private int generation;

	@Shadow private void checkOpen() { throw new AssertionError(); }
	@Shadow public abstract ByteBufferBuilder.Result build();

	@Unique private ByteBufferBuilder.Result[] vanadium$resultPool;
	@Unique private int vanadium$resultPoolCount;

	@Override
	public ByteBufferBuilder.Result vanadium$buildStagedResult() {
		if (this.vanadium$resultPoolCount > 0) {
			this.checkOpen();
			long start = this.nextResultOffset;
			long length = this.writeOffset - start;
			if (length == 0L) {
				return null;
			}
			if (length > Integer.MAX_VALUE) {
				throw new IllegalStateException("Maximum capacity of ByteBuffer exceeded (" + length + ")");
			}
			this.nextResultOffset = this.writeOffset;
			this.resultCount++;
			int idx = --this.vanadium$resultPoolCount;
			ByteBufferBuilder.Result reused = this.vanadium$resultPool[idx];
			this.vanadium$resultPool[idx] = null;
			((ByteBufferBuilderResultAccess) (Object) reused).vanadium$reinit(start, (int) length, this.generation);
			return reused;
		}
		ByteBufferBuilder.Result fresh = this.build();
		if (fresh != null && fresh instanceof ByteBufferBuilderResultAccess access) {
			access.vanadium$markStagedOwned();
		}
		return fresh;
	}

	@Override
	public void vanadium$recycleStagedResult(ByteBufferBuilder.Result result) {
		if (result == null || this.pointer == 0L || this.vanadium$resultPoolCount >= VANADIUM$MAX_POOLED_RESULTS) {
			return;
		}
		if (this.vanadium$resultPool == null) {
			this.vanadium$resultPool = new ByteBufferBuilder.Result[32];
		} else if (this.vanadium$resultPoolCount == this.vanadium$resultPool.length) {
			int nextLen = Math.min(VANADIUM$MAX_POOLED_RESULTS, this.vanadium$resultPool.length << 1);
			this.vanadium$resultPool = Arrays.copyOf(this.vanadium$resultPool, nextLen);
		}
		this.vanadium$resultPool[this.vanadium$resultPoolCount++] = result;
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$clearResultPoolOnClose(CallbackInfo ci) {
		if (this.vanadium$resultPool != null) {
			Arrays.fill(this.vanadium$resultPool, 0, this.vanadium$resultPoolCount, null);
			this.vanadium$resultPool = null;
			this.vanadium$resultPoolCount = 0;
		}
	}
}
