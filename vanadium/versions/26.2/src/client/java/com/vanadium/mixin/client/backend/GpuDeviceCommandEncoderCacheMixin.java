package com.vanadium.mixin.client.backend;

import com.vanadium.VanadiumCommon;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.GpuDeviceBackend;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.TracyGpuProfiler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reuses a single render-thread {@link CommandEncoder} wrapper on MC 26.2 {@link GpuDevice}
 * (matching Mojang's MC 26.3 {@code FrontendGpuDevice} singleton encoder) whenever no render pass
 * is currently active on the cached encoder and the underlying {@link CommandEncoderBackend} is
 * unchanged, eliminating hundreds of per-frame {@code CommandEncoder} allocations in GUI rendering,
 * chunk uploads, and Aurora blur passes.
 */
@Mixin(value = GpuDevice.class, priority = 500)
abstract class GpuDeviceCommandEncoderCacheMixin {
	@Shadow @Final private GpuDeviceBackend backend;
	@Shadow @Final private TracyGpuProfiler profiler;

	@Unique private CommandEncoder vanadium$cachedEncoder;

	/**
	 * @author Vanadium
	 * @reason Reuses one idle render-thread {@link CommandEncoder} wrapper when the backend encoder
	 *         matches and no render pass is active on it; allocates a fresh wrapper otherwise.
	 */
	@Overwrite
	public CommandEncoder createCommandEncoder() {
		CommandEncoderBackend encBackend = this.backend.createCommandEncoder();
		if ((VanadiumCommon.config().backendGlDispatchCache || VanadiumCommon.config().backendVulkanModernGpu)
				&& RenderSystem.isOnRenderThread()) {
			CommandEncoder cached = this.vanadium$cachedEncoder;
			if (cached != null
					&& cached instanceof CommandEncoderBackendAccessor access
					&& !access.vanadium$isInRenderPass()
					&& access.vanadium$backend() == encBackend) {
				return cached;
			}
			CommandEncoder fresh = new CommandEncoder(this.profiler, this.backend, encBackend);
			if (cached == null || !(cached instanceof CommandEncoderBackendAccessor access)
					|| access.vanadium$backend() != encBackend) {
				this.vanadium$cachedEncoder = fresh;
			}
			return fresh;
		}
		return new CommandEncoder(this.profiler, this.backend, encBackend);
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$clearCachedEncoder(CallbackInfo ci) {
		this.vanadium$cachedEncoder = null;
	}
}
