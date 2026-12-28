package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.VulkanDxgiAsyncPresenter;
import com.vanadium.render.backend.VulkanNativeLowLatency;
import com.vanadium.render.backend.VulkanPipelineCacheStore;
import com.vanadium.render.backend.VulkanQueueWait;
import com.vanadium.render.instancing.InstancedGpu;
import com.vanadium.render.terrain.vulkan.VulkanMeshTerrainEngine;
import com.vanadium.visuals.AnisotropyService;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vulkan.VulkanDevice;
import org.lwjgl.vulkan.VkDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Releases Vanadium's Vulkan resources while the device and allocator are still alive.
 */
@Mixin(VulkanDevice.class)
abstract class VulkanDevicePipelineCacheSaveMixin {
	@Shadow
	public abstract VkDevice vkDevice();

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$saveAndDestroyPipelineCache(CallbackInfo ci) {
		try {
			try {
				InstancedGpu.closeVulkanDevice();
			} finally {
				VulkanMeshTerrainEngine.get().closeDevice((VulkanDevice) (Object) this);
			}
		} finally {
			try {
				// Anisotropy samplers are owned Blaze3D objects; close them while the device can
				// still destroy them, even if the mesh-engine teardown above threw. This backend's
				// GpuDevice wrapper is still registered in RenderSystem during backend close, so
				// this resolves to the exact instance the service cached (null/mismatch no-op).
				AnisotropyService.onDeviceClose(RenderSystem.tryGetDevice());
			} finally {
				VulkanPipelineCacheStore.saveAndDestroy(this.vkDevice());
			}
		}
	}

	@Inject(method = "close", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/vulkan/VulkanCommandEncoder;destroy()V", shift = At.Shift.AFTER))
	private void vanadium$destroyReflexSemaphore(CallbackInfo ci) {
		VulkanDxgiAsyncPresenter.ensureWorkerVulkanStoppedForShutdown(VulkanQueueWait.TEARDOWN_WAIT_NS);
		VulkanNativeLowLatency.onDeviceClosed(this.vkDevice());
	}
}
