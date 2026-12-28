package com.vanadium.mixin.client.backend;

import com.vanadium.core.pacing.DxgiOwnershipPolicy;
import com.vanadium.platform.BorderlessFlipWindow;
import com.vanadium.platform.Win32BufferedRawMouse;
import com.vanadium.platform.Win32DisplayRuntime;
import com.vanadium.render.backend.GlDxgiAsyncPresenter;
import com.vanadium.render.backend.GlEncoderBridge;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlSurface;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.GpuSurface;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Integrates {@link GlDxgiAsyncPresenter} on uncapped Windows OpenGL frames (with instant live
 * fallback to stock WGL {@code glfwSwapBuffers} for VSync, capped FPS, pause/title screens,
 * capture, or unsupported drivers) and notifies {@link VanadiumPacerRuntime} on surface
 * reconfiguration.
 */
@Mixin(GlSurface.class)
abstract class GlSurfaceMixin {
	@Shadow @Final private long windowHandle;
	@Shadow private int swapchainWidth;
	@Shadow private int swapchainHeight;

	@Unique private boolean vanadium$uncappedMode;
	@Unique private boolean vanadium$dxgiPresentedThisFrame;
	@Unique private DxgiOwnershipPolicy.GlTrial vanadium$trial;
	@Unique private boolean vanadium$sampleNative;
	@Unique private long vanadium$swapStart;

	@Inject(method = "configure", at = @At("RETURN"))
	private void vanadium$noteConfigure(GpuSurface.Configuration config, CallbackInfo ci) {
		VanadiumPacerRuntime.onSurfaceConfigured();
		if (!GlDxgiAsyncPresenter.ownsCurrentFrame()) GlDxgiAsyncPresenter.resetAutoTrial();
		if (vanadium$trial != null) vanadium$trial.reset();
		vanadium$sampleNative = false;
		boolean uncapped = config != null && config.presentMode() != GpuSurface.PresentMode.FIFO;
		this.vanadium$uncappedMode = uncapped;
		if (!uncapped) {
			GlDxgiAsyncPresenter.hideAndDrain();
		}
	}

	@Inject(method = "blitFromTexture", at = @At("HEAD"), cancellable = true)
	private void vanadium$asyncDxgiBlit(CommandEncoderBackend encoder, GpuTextureView textureView, CallbackInfo ci) {
		this.vanadium$dxgiPresentedThisFrame = false;
		vanadium$sampleNative = false;
		if (GlDxgiAsyncPresenter.isAutoTrial() && !GlDxgiAsyncPresenter.ownsCurrentFrame()) {
			// A native frame wait helper is created only for AMD on Windows.
			boolean eligible = vanadium$uncappedMode && encoder instanceof GlEncoderBridge bridge
				&& bridge.vanadium$nativeFrameWait() != null && Win32DisplayRuntime.isBorderlessActive()
				&& Win32BufferedRawMouse.isActive() && VanadiumPacerRuntime.allowGlFrameProbe()
				&& !VanadiumPacerRuntime.isTransientDxgiState(Minecraft.getInstance());
			if (!eligible) {
				GlDxgiAsyncPresenter.resetAutoTrial();
				if (vanadium$trial != null) vanadium$trial.reset();
				if (GlDxgiAsyncPresenter.needsDrainForNative()) GlDxgiAsyncPresenter.hideAndDrain();
				else GlDxgiAsyncPresenter.noteNativeFrame();
				return;
			}
			if (!GlDxgiAsyncPresenter.isEnabled()) {
				if (vanadium$trial == null) vanadium$trial = new DxgiOwnershipPolicy.GlTrial();
				vanadium$sampleNative = true;
				return;
			}
		}
		if (!GlDxgiAsyncPresenter.isEnabled()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		boolean owns = GlDxgiAsyncPresenter.ownsCurrentFrame();
		boolean uncappedGameplay = this.vanadium$uncappedMode && VanadiumPacerRuntime.allowGlDeepQueue()
			&& (owns || !VanadiumPacerRuntime.isTransientDxgiState(mc));
		boolean stickyTransient = !uncappedGameplay && this.vanadium$uncappedMode && owns
			&& VanadiumPacerRuntime.canStayOnDxgiForTransientFrame(mc);
		boolean allow = uncappedGameplay || stickyTransient;
		if (!allow || textureView == null || !(textureView.texture() instanceof GlTexture glTex)) {
			// Real handoff to native WGL: hide and drain DXGI BEFORE native blit/swap so WGL never presents under a visible child HWND.
			if (GlDxgiAsyncPresenter.needsDrainForNative()) {
				GlDxgiAsyncPresenter.hideAndDrain();
			} else {
				GlDxgiAsyncPresenter.noteNativeFrame();
			}
			return;
		}
		boolean exclusiveFs = vanadium$isExclusiveFullscreen();
		if (exclusiveFs) {
			if (GlDxgiAsyncPresenter.needsDrainForNative()) {
				GlDxgiAsyncPresenter.hideAndDrain();
			} else {
				GlDxgiAsyncPresenter.noteNativeFrame();
			}
			return;
		}
		GlEncoderBridge glBridge = null;
		long priorSubmitIdx = 0L;
		if (encoder instanceof GlEncoderBridge bridge) {
			glBridge = bridge;
			bridge.vanadium$flushBeforeExternalPresent();
			priorSubmitIdx = bridge.vanadium$currentSubmitIndex() - 1L;
		}
		GlStateManager._disableScissorTest();
		GlStateManager._colorMask(15);
		if (GlDxgiAsyncPresenter.tryBlitAndQueue(
			this.windowHandle,
			glTex,
			glTex.glId(),
			textureView.getWidth(0),
			textureView.getHeight(0),
			this.swapchainWidth,
			this.swapchainHeight,
			true,
			false,
			priorSubmitIdx,
			VanadiumPacerRuntime.needsDxgiPromptDisplay(mc)
		)) {
			if (glBridge != null) {
				glBridge.vanadium$markSubmitCompletedThrough(GlDxgiAsyncPresenter.completedPriorSubmitIndex());
			}
			this.vanadium$dxgiPresentedThisFrame = true;
			ci.cancel();
		} else {
			if (GlDxgiAsyncPresenter.needsDrainForNative()) {
				GlDxgiAsyncPresenter.hideAndDrain();
			} else {
				GlDxgiAsyncPresenter.noteNativeFrame();
			}
		}
	}

	@Inject(method = "present", at = @At("HEAD"), cancellable = true)
	private void vanadium$asyncDxgiPresent(CallbackInfo ci) {
		vanadium$swapStart = vanadium$sampleNative ? System.nanoTime() : 0L;
		vanadium$sampleNative = false;
		if (this.vanadium$dxgiPresentedThisFrame) {
			this.vanadium$dxgiPresentedThisFrame = false;
			ci.cancel();
		}
	}

	@Inject(method = "present", at = @At("TAIL"))
	private void vanadium$hideDxgiAfterWglSwap(CallbackInfo ci) {
		if (vanadium$swapStart != 0L) {
			long now = System.nanoTime();
			if (vanadium$trial.observe(now, now - vanadium$swapStart)) {
				vanadium$trial.reset();
				GlDxgiAsyncPresenter.qualifyAutoTrial();
			}
			vanadium$swapStart = 0L;
		}
		// Stock WGL SwapBuffers just updated the parent window; now drain and hide DXGI child cleanly (zero flash).
		if (GlDxgiAsyncPresenter.needsDrainForNative()) {
			GlDxgiAsyncPresenter.hideAndDrain();
		} else {
			GlDxgiAsyncPresenter.noteNativeFrame();
		}
	}

	@Unique
	private static boolean vanadium$isExclusiveFullscreen() {
		if (Win32DisplayRuntime.isBorderlessActive()) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		return mc != null && (Object) mc.getWindow() instanceof BorderlessFlipWindow window
			&& window.vanadium$isExclusiveFullscreen();
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$destroyDxgiPresenter(CallbackInfo ci) {
		this.vanadium$dxgiPresentedThisFrame = false;
		GlDxgiAsyncPresenter.destroy();
	}
}
