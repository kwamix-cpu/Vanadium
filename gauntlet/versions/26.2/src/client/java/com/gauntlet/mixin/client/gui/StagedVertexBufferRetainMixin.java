package com.gauntlet.mixin.client.gui;

import com.gauntlet.render.backend.StagedDrawExecuteInfoCache;
import com.gauntlet.render.gui.StagedVertexBufferRetainAccess;
import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Reuses immutable {@link StagedVertexBuffer.ExecuteInfo} records via a 4-slot ring on each
 * {@link StagedVertexBuffer.Draw} (covering both retained GUI frames and rotating swapchain GPU
 * vertex/index buffers without MixinExtras {@code @WrapMethod} lambda allocations), and exposes
 * buffer liveness & staging-pool end-frame hooks for retained static GUI frames.
 */
@Mixin(StagedVertexBuffer.class)
abstract class StagedVertexBufferRetainMixin implements StagedVertexBufferRetainAccess {
	@Unique private static final MethodHandle GAUNTLET$STAGING_POOL_GETTER = gauntlet$resolveStagingPoolGetter();

	@Shadow private GpuBuffer currentVertexBuffer;
	@Shadow private GpuBuffer currentIndexBuffer;

	@Unique
	private static MethodHandle gauntlet$resolveStagingPoolGetter() {
		try {
			Class<?> poolClass = Class.forName("net.minecraft.client.renderer.StagedVertexBuffer$GpuBufferPool");
			return MethodHandles.lookup().findGetter(StagedVertexBuffer.class, "stagingGpuBufferPool", poolClass);
		} catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	@Redirect(
		method = "getExecuteInfo",
		at = @At(value = "NEW", target = "net/minecraft/client/renderer/StagedVertexBuffer$ExecuteInfo")
	)
	private StagedVertexBuffer.ExecuteInfo gauntlet$reuseExecuteInfo(
		GpuBuffer vertexBuffer,
		GpuBuffer indexBuffer,
		IndexType indexType,
		int baseVertex,
		int firstIndex,
		int indexCount,
		StagedVertexBuffer.Draw draw
	) {
		if (draw instanceof StagedDrawExecuteInfoCache cache) {
			StagedVertexBuffer.ExecuteInfo hit = cache.gauntlet$findExecuteInfo(
				vertexBuffer, indexBuffer, indexType, baseVertex, firstIndex, indexCount, null);
			if (hit != null) {
				return hit;
			}
			StagedVertexBuffer.ExecuteInfo created = new StagedVertexBuffer.ExecuteInfo(
				vertexBuffer, indexBuffer, indexType, baseVertex, firstIndex, indexCount);
			cache.gauntlet$storeExecuteInfo(created, indexBuffer, null);
			return created;
		}
		return new StagedVertexBuffer.ExecuteInfo(
			vertexBuffer, indexBuffer, indexType, baseVertex, firstIndex, indexCount);
	}

	@Override
	public boolean gauntlet$hasLiveUploadedBuffer() {
		GpuBuffer vb = this.currentVertexBuffer;
		if (vb == null || vb.isClosed()) {
			return false;
		}
		GpuBuffer ib = this.currentIndexBuffer;
		return ib == null || !ib.isClosed();
	}

	@Override
	public void gauntlet$endStagingFrame() {
		try {
			Object pool = GAUNTLET$STAGING_POOL_GETTER.invoke(this);
			if (pool instanceof PoolEndFrame endFrame) {
				endFrame.gauntlet$endFrame(RenderSystem.getDevice());
			}
		} catch (Throwable t) {
			throw new RuntimeException(t);
		}
	}
}
