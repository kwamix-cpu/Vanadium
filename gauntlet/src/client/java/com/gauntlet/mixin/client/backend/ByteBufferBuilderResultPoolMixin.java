package com.gauntlet.mixin.client.backend;

import com.gauntlet.render.backend.ByteBufferBuilderPoolAccess;
import com.gauntlet.render.backend.ByteBufferBuilderResultAccess;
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
	@Unique private static final int GAUNTLET$MAX_POOLED_RESULTS = 256;

	@Shadow private long pointer;
	@Shadow private long writeOffset;
	@Shadow private long nextResultOffset;
	@Shadow private int resultCount;
	@Shadow private int generation;

	@Shadow private void checkOpen() { throw new AssertionError(); }
	@Shadow public abstract ByteBufferBuilder.Result build();

	@Unique private ByteBufferBuilder.Result[] gauntlet$resultPool;
	@Unique private int gauntlet$resultPoolCount;

	@Override
	public ByteBufferBuilder.Result gauntlet$buildStagedResult() {
		if (this.gauntlet$resultPoolCount > 0) {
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
			int idx = --this.gauntlet$resultPoolCount;
			ByteBufferBuilder.Result reused = this.gauntlet$resultPool[idx];
			this.gauntlet$resultPool[idx] = null;
			((ByteBufferBuilderResultAccess) (Object) reused).gauntlet$reinit(start, (int) length, this.generation);
			return reused;
		}
		ByteBufferBuilder.Result fresh = this.build();
		if (fresh != null && fresh instanceof ByteBufferBuilderResultAccess access) {
			access.gauntlet$markStagedOwned();
		}
		return fresh;
	}

	@Override
	public void gauntlet$recycleStagedResult(ByteBufferBuilder.Result result) {
		if (result == null || this.pointer == 0L || this.gauntlet$resultPoolCount >= GAUNTLET$MAX_POOLED_RESULTS) {
			return;
		}
		if (this.gauntlet$resultPool == null) {
			this.gauntlet$resultPool = new ByteBufferBuilder.Result[32];
		} else if (this.gauntlet$resultPoolCount == this.gauntlet$resultPool.length) {
			int nextLen = Math.min(GAUNTLET$MAX_POOLED_RESULTS, this.gauntlet$resultPool.length << 1);
			this.gauntlet$resultPool = Arrays.copyOf(this.gauntlet$resultPool, nextLen);
		}
		this.gauntlet$resultPool[this.gauntlet$resultPoolCount++] = result;
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void gauntlet$clearResultPoolOnClose(CallbackInfo ci) {
		if (this.gauntlet$resultPool != null) {
			Arrays.fill(this.gauntlet$resultPool, 0, this.gauntlet$resultPoolCount, null);
			this.gauntlet$resultPool = null;
			this.gauntlet$resultPoolCount = 0;
		}
	}
}
