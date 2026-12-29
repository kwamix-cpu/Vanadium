package com.vanadium.mixin.client.ui;

import com.vanadium.VanadiumCommon;
import com.vanadium.platform.BorderlessFlipWindow;
import com.vanadium.platform.RenderPlatform;
import com.vanadium.platform.Win32DisplayRuntime;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import org.lwjgl.sdl.SDLVideo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 26.3 sizes its borderless fullscreen window one pixel wider than the monitor and hides the extra
 * column from the framebuffer, so drivers never promote it to exclusive fullscreen. That window
 * can never get Independent Flip either: DWM composites every frame and spills 1 px onto adjacent
 * monitors. With Borderless Flip Optimization on, the window matches the monitor exactly, strips
 * lingering Win32 frame/border styles & Win11 rounded corners, and lets Vulkan disallow implicit
 * FSE cleanly via {@code VK_EXT_full_screen_exclusive}.
 *
 * <p>Tracks manual exact/legacy borderless, SDL-managed desktop borderless, and exclusive
 * fullscreen as distinct applied outcomes, and only commits geometry once SDL reports success.
 */
@Mixin(Window.class)
public abstract class WindowBorderlessFlipMixin implements BorderlessFlipWindow {
	@Shadow private boolean fullscreen;
	@Shadow private boolean borderlessFullscreen;
	@Shadow private boolean exclusiveFullscreen;

	@Shadow public abstract long handle();
	@Shadow private void setMode() { throw new AssertionError(); }

	@Unique private boolean vanadium$flip;
	@Unique private boolean vanadium$rectApplied;
	@Unique private boolean vanadium$sdlBorderless;
	@Unique private int vanadium$pendingX;
	@Unique private int vanadium$pendingY;
	@Unique private int vanadium$pendingW;
	@Unique private int vanadium$pendingH;

	@Inject(method = "applyBorderlessFullscreenWindow", at = @At("HEAD"))
	private void vanadium$chooseFlip(CallbackInfoReturnable<Boolean> cir) {
		vanadium$flip = VanadiumCommon.config().borderlessFlipOptimization;
		vanadium$rectApplied = false;
		vanadium$sdlBorderless = false;
		vanadium$pendingX = 0;
		vanadium$pendingY = 0;
		vanadium$pendingW = 0;
		vanadium$pendingH = 0;
	}

	@WrapOperation(
		method = "applyBorderlessFullscreenWindow",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;setWindowSizeAndPosition(IIII)Z")
	)
	private boolean vanadium$exactBorderlessRect(Window self, int x, int y, int width, int height,
												 Operation<Boolean> original) {
		int exactWidth = vanadium$flip ? width - 1 : width;
		boolean ok = original.call(self, x, y, exactWidth, height);
		if (ok) {
			vanadium$rectApplied = true;
			vanadium$pendingX = x;
			vanadium$pendingY = y;
			vanadium$pendingW = exactWidth;
			vanadium$pendingH = height;
		}
		return ok;
	}

	@Inject(method = "applyBorderlessFullscreenWindow", at = @At("RETURN"))
	private void vanadium$noteBorderless(CallbackInfoReturnable<Boolean> cir) {
		boolean ok = cir.getReturnValueZ();
		if (ok && borderlessFullscreen && vanadium$rectApplied) {
			vanadium$sdlBorderless = false;
			Win32DisplayRuntime.onBorderlessChanged(vanadium$hwnd(), true, vanadium$flip,
				vanadium$pendingX, vanadium$pendingY, vanadium$pendingW, vanadium$pendingH);
		} else if (ok && !borderlessFullscreen && !exclusiveFullscreen) {
			// Vanilla fell back to SDL-managed desktop borderless fullscreen (not exclusive).
			vanadium$sdlBorderless = true;
			vanadium$flip = false;
			vanadium$rectApplied = false;
			Win32DisplayRuntime.onBorderlessChanged(vanadium$hwnd(), true, false);
		} else {
			vanadium$sdlBorderless = false;
			vanadium$flip = false;
			vanadium$rectApplied = false;
			Win32DisplayRuntime.onBorderlessChanged(vanadium$hwnd(), false, false);
		}
		vanadium$invalidateSurfaceIfReady();
	}

	@Inject(method = "leaveBorderlessFullscreenWindow", at = @At("HEAD"))
	private void vanadium$noteLeave(CallbackInfo ci) {
		if (borderlessFullscreen) {
			vanadium$flip = false;
			vanadium$rectApplied = false;
			Win32DisplayRuntime.onBorderlessChanged(vanadium$hwnd(), false, false);
			vanadium$invalidateSurfaceIfReady();
		}
	}

	@Inject(method = "setMode", at = @At("RETURN"))
	private void vanadium$syncAppliedFullscreenState(CallbackInfo ci) {
		if (!fullscreen) {
			boolean wasBorderless = Win32DisplayRuntime.isBorderlessActive();
			vanadium$sdlBorderless = false;
			vanadium$flip = false;
			vanadium$rectApplied = false;
			Win32DisplayRuntime.onBorderlessChanged(vanadium$hwnd(), false, false);
			if (wasBorderless) {
				vanadium$invalidateSurfaceIfReady();
			}
			return;
		}
		if (!borderlessFullscreen) {
			vanadium$flip = false;
			vanadium$rectApplied = false;
			vanadium$sdlBorderless = !exclusiveFullscreen;
			Win32DisplayRuntime.onBorderlessChanged(vanadium$hwnd(), vanadium$sdlBorderless, false);
		}
	}

	@Inject(method = "setExclusiveFullscreen", at = @At("RETURN"))
	private void vanadium$reconfigureOnExclusiveChange(boolean exclusive, CallbackInfo ci) {
		vanadium$invalidateSurfaceIfReady();
	}

	@Inject(method = "onDisplayModeChanged", at = @At("RETURN"))
	private void vanadium$reapplyBorderlessOnDisplayModeChange(int displayId, CallbackInfo ci) {
		if (!borderlessFullscreen) {
			return;
		}
		int ownDisplay = SDLVideo.SDL_GetDisplayForWindow(handle());
		if (displayId == 0 || ownDisplay == 0 || ownDisplay == displayId) {
			vanadium$reapplyBorderlessFlip();
		}
	}

	@Inject(method = "framebufferWidthPadding", at = @At("HEAD"), cancellable = true)
	private void vanadium$noPadding(CallbackInfoReturnable<Integer> cir) {
		if (borderlessFullscreen && vanadium$flip && vanadium$rectApplied) {
			cir.setReturnValue(0);
		}
	}

	@Override
	public void vanadium$reapplyBorderlessFlip() {
		if (borderlessFullscreen) {
			setMode();
			vanadium$invalidateSurfaceIfReady();
		}
	}

	@Override
	public boolean vanadium$isBorderlessFullscreen() {
		return borderlessFullscreen || (fullscreen && vanadium$sdlBorderless);
	}

	@Override
	public boolean vanadium$isExclusiveFullscreen() {
		return fullscreen && exclusiveFullscreen && !borderlessFullscreen && !vanadium$sdlBorderless;
	}

	@Unique
	private static void vanadium$invalidateSurfaceIfReady() {
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.windowSurface() != null) {
			mc.invalidateSurfaceConfiguration();
		}
	}

	@Unique
	private long vanadium$hwnd() {
		return RenderPlatform.nativeWindowHandle(handle());
	}
}
