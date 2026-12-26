package com.vanadium.render.backend;

import com.vanadium.VanadiumClient;
import com.vanadium.VanadiumCommon;
import com.vanadium.api.VanadiumApi;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderSystem;

public final class DispatchSettings {
	private static volatile boolean glDispatchInitialized;
	private static volatile boolean glDispatchLatched;
	private static volatile long glDispatchApiGen = Long.MIN_VALUE;
	private static volatile long glDispatchHookGen = Long.MIN_VALUE;

	private DispatchSettings() {}

	public interface GlUniformState {
		boolean vanadium$hasDirtyUniforms(long uniformBufferMask);
	}

	/**
	 * Render-thread OpenGL dispatch-cache check (refreshed live at {@code GlCommandEncoder.<init>},
	 * {@code createRenderPass}, and {@code submit}, and immediately invalidated whenever either the
	 * registered {@link VanadiumApi.Service} or shader hooks change). Off-thread callers always
	 * bypass render-thread state caches.
	 */
	public static boolean glDispatch() {
		if (!RenderSystem.isOnRenderThread()) {
			return false;
		}
		VanadiumApi.Registration apiReg = VanadiumApi.currentRegistration();
		VanadiumClient.ShaderHookSnapshot hookSnap = VanadiumClient.currentShaderHookSnapshot();
		if (!glDispatchInitialized || glDispatchApiGen != apiReg.generation() || glDispatchHookGen != hookSnap.generation()) {
			return refreshGlDispatch();
		}
		return glDispatchLatched;
	}

	public static boolean refreshGlDispatch() {
		if (!RenderSystem.isOnRenderThread()) {
			return false;
		}
		VanadiumApi.Registration apiReg = VanadiumApi.currentRegistration();
		VanadiumClient.ShaderHookSnapshot hookSnap = VanadiumClient.currentShaderHookSnapshot();
		boolean active = VanadiumCommon.config().backendGlDispatchCache
			&& !VanadiumClient.isExternalShaderPackActiveLive(apiReg, hookSnap);
		long apiGen = apiReg.generation();
		long hookGen = hookSnap.generation();
		if (glDispatchInitialized && glDispatchLatched == active && glDispatchApiGen == apiGen && glDispatchHookGen == hookGen) {
			return active;
		}
		glDispatchLatched = active;
		glDispatchApiGen = apiGen;
		glDispatchHookGen = hookGen;
		glDispatchInitialized = true;
		return active;
	}

	/** Live check respecting the registered {@code VanadiumApi.Service} and live Iris state. */
	public static boolean externalShaderPack() {
		return VanadiumClient.isExternalShaderPackActiveLive();
	}

	public static boolean sameSlice(GpuBufferSlice previous, GpuBufferSlice next) {
		return previous != null && next != null
			&& sameSlice(previous, next.buffer(), next.offset(), next.length());
	}

	public static boolean sameSlice(GpuBufferSlice previous, GpuBuffer buffer, long offset, long length) {
		return previous != null && previous.buffer() == buffer
			&& previous.offset() == offset && previous.length() == length;
	}
}
