package com.vanadium.mixin.client.backend;

import com.vanadium.VanadiumCommon;
import com.vanadium.render.backend.DynamicGpuDataFastMarker;
import com.vanadium.render.backend.DynamicGpuDataTransformFast;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.DynamicGpuDataStorageMapped;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Pre-sizes MC 26.3's {@code Dynamic Transforms UBO} ring to avoid repeated mid-frame buffer
 * reallocations and routes {@code writeTransform} calls through
 * {@link DynamicGpuDataTransformFast} to eliminate {@code DynamicGpuData$Transform} record
 * allocations and safely snapshot caller matrices by value.
 */
@Mixin(value = DynamicGpuData.class, priority = 500)
abstract class DynamicGpuDataFastMixin implements DynamicGpuDataFastMarker {
	@Shadow @Final private static Vector4fc WHITE;
	@Shadow @Final private static Vector3fc NO_OFFSET;
	@Shadow @Final private static Matrix4fc IDENTITY_TEXTURE_TRANSFORM;
	@Shadow @Final private DynamicGpuDataStorageMapped<DynamicGpuData.Transform> transforms;

	@Override
	public boolean vanadium$snapshotsByValue() {
		return this.transforms instanceof DynamicGpuDataTransformFast;
	}

	@WrapOperation(
		method = "<init>",
		at = @At(
			value = "NEW",
			target = "(Ljava/lang/String;III)Lnet/minecraft/client/renderer/DynamicGpuDataStorageMapped;"
		)
	)
	private DynamicGpuDataStorageMapped<?> vanadium$presizeDynamicGpuData(
			String label, int blockSize, int usage, int initialCapacity,
			Operation<DynamicGpuDataStorageMapped<?>> original) {
		int cap = initialCapacity;
		if (VanadiumCommon.config().backendVulkanDispatchCache || VanadiumCommon.config().backendGlDispatchCache) {
			if ("Dynamic Transforms UBO".equals(label)) {
				cap = Math.max(cap, 128);
			}
		}
		return original.call(label, blockSize, usage, cap);
	}

	/**
	 * @author Vanadium
	 * @reason Routes through value-snapshotting fast path without allocating a {@code Transform} record.
	 */
	@Overwrite
	public GpuBufferSlice writeTransform(Matrix4f modelView) {
		if (this.transforms instanceof DynamicGpuDataTransformFast fast) {
			return fast.vanadium$writeTransformFast(modelView, WHITE, NO_OFFSET, IDENTITY_TEXTURE_TRANSFORM);
		}
		return this.transforms.writeData(new DynamicGpuData.Transform(modelView, WHITE, NO_OFFSET, IDENTITY_TEXTURE_TRANSFORM));
	}

	/**
	 * @author Vanadium
	 * @reason Routes through value-snapshotting fast path without allocating a {@code Transform} record.
	 */
	@Overwrite
	public GpuBufferSlice writeTransform(Matrix4f modelView, Vector4f colorModulator) {
		if (this.transforms instanceof DynamicGpuDataTransformFast fast) {
			return fast.vanadium$writeTransformFast(modelView, colorModulator, NO_OFFSET, IDENTITY_TEXTURE_TRANSFORM);
		}
		return this.transforms.writeData(new DynamicGpuData.Transform(modelView, colorModulator, NO_OFFSET, IDENTITY_TEXTURE_TRANSFORM));
	}

	/**
	 * @author Vanadium
	 * @reason Routes through value-snapshotting fast path without allocating a {@code Transform} record.
	 */
	@Overwrite
	public GpuBufferSlice writeTransform(Matrix4f modelView, Matrix4f textureMatrix) {
		if (this.transforms instanceof DynamicGpuDataTransformFast fast) {
			return fast.vanadium$writeTransformFast(modelView, WHITE, NO_OFFSET, textureMatrix);
		}
		return this.transforms.writeData(new DynamicGpuData.Transform(modelView, WHITE, NO_OFFSET, textureMatrix));
	}

	/**
	 * @author Vanadium
	 * @reason Routes through value-snapshotting fast path without allocating a {@code Transform} record.
	 */
	@Overwrite
	public GpuBufferSlice writeTransform(Matrix4f modelView, Vector4f colorModulator, Vector3f modelOffset, Matrix4f textureMatrix) {
		if (this.transforms instanceof DynamicGpuDataTransformFast fast) {
			return fast.vanadium$writeTransformFast(modelView, colorModulator, modelOffset, textureMatrix);
		}
		return this.transforms.writeData(new DynamicGpuData.Transform(modelView, colorModulator, modelOffset, textureMatrix));
	}

	/**
	 * @author Vanadium
	 * @reason Keeps {@code writeTransform(Transform)} coherent with value-snapshotting cache.
	 */
	@Overwrite
	public GpuBufferSlice writeTransform(DynamicGpuData.Transform transform) {
		if (this.transforms instanceof DynamicGpuDataTransformFast fast) {
			return fast.vanadium$writeTransformFast(
				transform.modelView(), transform.colorModulator(), transform.modelOffset(), transform.textureMatrix());
		}
		return this.transforms.writeData(transform);
	}
}
