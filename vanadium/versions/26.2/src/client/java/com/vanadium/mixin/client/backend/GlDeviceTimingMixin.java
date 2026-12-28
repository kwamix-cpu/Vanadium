package com.vanadium.mixin.client.backend;

import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.util.function.Supplier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The Vulkan pipeline and buffer counters have separate hooks. Only time real GL work on misses. */
@Mixin(targets = "com.mojang.blaze3d.opengl.GlDevice")
abstract class GlDeviceTimingMixin {
	@Unique private long vanadium$glPipelineStart;
	@Unique private boolean vanadium$glBufferActive;

	@Inject(method = "compilePipeline", at = @At("HEAD"))
	private void vanadium$startGlPipeline(CallbackInfoReturnable<?> cir) {
		if (FrameStallDiagnostics.isEnabled() && RenderSystem.isOnRenderThread()) {
			vanadium$glPipelineStart = System.nanoTime();
		}
	}

	@Inject(method = "compilePipeline", at = @At("RETURN"))
	private void vanadium$endGlPipeline(RenderPipeline pipeline, ShaderSource source, CallbackInfoReturnable<?> cir) {
		if (vanadium$glPipelineStart != 0L && RenderSystem.isOnRenderThread()) {
			long elapsed = System.nanoTime() - vanadium$glPipelineStart;
			vanadium$glPipelineStart = 0L;
			FrameStallDiagnostics.addPipelineCompileNs(elapsed, elapsed >= 500_000L ? pipeline.getLocation().toString() : null);
		}
	}

	@WrapMethod(method = "createBuffer(Ljava/util/function/Supplier;IJ)Lcom/mojang/blaze3d/buffers/GpuBuffer;")
	private GpuBuffer vanadium$timeGlBuffer(Supplier<String> label, int usage, long size, Operation<GpuBuffer> original) {
		boolean track = !vanadium$glBufferActive && FrameStallDiagnostics.isEnabled() && RenderSystem.isOnRenderThread();
		long start = 0L;
		if (track) {
			vanadium$glBufferActive = true;
			start = System.nanoTime();
		}
		try {
			GpuBuffer created = original.call(label, usage, size);
			if (track) {
				long elapsed = System.nanoTime() - start;
				long bytes = created != null ? created.size() : size;
				vanadium$recordGlBuffer(usage, bytes, elapsed);
			}
			return created;
		} finally {
			if (track) {
				vanadium$glBufferActive = false;
			}
		}
	}

	@WrapMethod(method = "createBuffer(Ljava/util/function/Supplier;ILjava/nio/ByteBuffer;)Lcom/mojang/blaze3d/buffers/GpuBuffer;")
	private GpuBuffer vanadium$timeGlUpload(Supplier<String> label, int usage, ByteBuffer data, Operation<GpuBuffer> original) {
		boolean track = !vanadium$glBufferActive && FrameStallDiagnostics.isEnabled() && RenderSystem.isOnRenderThread();
		long start = 0L;
		long requested = data != null ? data.remaining() : -1L;
		if (track) {
			vanadium$glBufferActive = true;
			start = System.nanoTime();
		}
		try {
			GpuBuffer created = original.call(label, usage, data);
			if (track) {
				long elapsed = System.nanoTime() - start;
				long bytes = created != null ? created.size() : requested;
				vanadium$recordGlBuffer(usage, bytes, elapsed);
			}
			return created;
		} finally {
			if (track) {
				vanadium$glBufferActive = false;
			}
		}
	}

	@Unique
	private static void vanadium$recordGlBuffer(int usage, long bytes, long elapsed) {
		// Never invoke caller-supplied debug label suppliers here; vanilla may already have evaluated
		// them and third-party suppliers can carry side effects. Report size and usage flags instead.
		String detail = elapsed >= 500_000L ? "GL/" + bytes + "B/u0x" + Integer.toHexString(usage) : null;
		FrameStallDiagnostics.addBufferCreateNs(elapsed, detail);
	}
}
