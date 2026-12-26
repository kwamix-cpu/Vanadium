package com.gauntlet.render.backend;

import com.gauntlet.GauntletClient;
import com.gauntlet.GauntletCommon;
import com.gauntlet.api.GauntletApi;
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
		boolean gauntlet$hasDirtyUniforms(long uniformBufferMask);
	}

	/**
	 * Render-thread OpenGL dispatch-cache check (refreshed live at {@code GlCommandEncoder.<init>},
	 * {@code createRenderPass}, and {@code submit}, and immediately invalidated whenever either the
	 * registered {@link GauntletApi.Service} or shader hooks change). Off-thread callers always
	 * bypass render-thread state caches.
	 */
	public static boolean glDispatch() {
		if (!RenderSystem.isOnRenderThread()) {
			return false;
		}
		GauntletApi.Registration apiReg = GauntletApi.currentRegistration();
		GauntletClient.ShaderHookSnapshot hookSnap = GauntletClient.currentShaderHookSnapshot();
		if (!glDispatchInitialized || glDispatchApiGen != apiReg.generation() || glDispatchHookGen != hookSnap.generation()) {
			return refreshGlDispatch();
		}
		return glDispatchLatched;
	}

	public static boolean refreshGlDispatch() {
		if (!RenderSystem.isOnRenderThread()) {
			return false;
		}
		GauntletApi.Registration apiReg = GauntletApi.currentRegistration();
		GauntletClient.ShaderHookSnapshot hookSnap = GauntletClient.currentShaderHookSnapshot();
		boolean active = GauntletCommon.config().backendGlDispatchCache
			&& !GauntletClient.isExternalShaderPackActiveLive(apiReg, hookSnap);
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

	/** Live check respecting the registered {@code GauntletApi.Service} and live Iris state. */
	public static boolean externalShaderPack() {
		return GauntletClient.isExternalShaderPackActiveLive();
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
