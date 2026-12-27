package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.GuiFeatures;
import com.vanadium.render.gui.GuiItemBatchAccess;
import com.vanadium.render.gui.GuiRetainedFrameCache;
import com.vanadium.render.gui.GuiRetainedFrameInvalidator;
import com.vanadium.render.gui.HudPacer;
import com.vanadium.render.gui.StagedVertexBufferRetainAccess;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiItemAtlas;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.state.WindowRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Retains uploaded {@link StagedVertexBuffer} GPU buffers and {@code draws} across consecutive
 * frames whenever the freshly extracted {@link GuiRenderState} matches the previous frame
 * bit-for-bit, skipping {@code GuiRenderer.prepare()} and {@code vertexBuffer.upload()} while
 * keeping {@code Gui.extractRenderState()}, Aurora's glass/post-effect hook at {@code prepare()},
 * Iris's {@code render()} wrapper, MC 26.3's {@code resizeAllAutoStorageIndexBuffers()}, and
 * {@code GuiRendererTextBatchMixin}'s {@code renderState.reset()} hook intact.
 */
@Mixin(GuiRenderer.class)
abstract class GuiRendererRetainedFrameMixin {
	@Shadow @Final private GuiRenderState renderState;
	@Shadow @Final private List<?> draws;
	@Shadow @Final private StagedVertexBuffer vertexBuffer;
	@Shadow @Final private Map<Object, ?> oversizedItemRenderers;
	@Shadow private GuiItemAtlas itemAtlas;
	@Shadow private int firstDrawIndexAfterBlur;

	@Shadow protected abstract void clearUnusedOversizedItemRenderers();

	@Unique private final GuiRetainedFrameCache vanadium$retainedCache = new GuiRetainedFrameCache();
	@Unique private boolean vanadium$retained;
	@Unique private boolean vanadium$hitThisFrame;
	@Unique private boolean vanadium$retainThisFrame;
	@Unique private final GuiRetainedFrameCache.Backoff vanadium$backoff = new GuiRetainedFrameCache.Backoff();

	@Unique
	private void vanadium$flushRetained() {
		if (this.vanadium$retained) {
			this.vanadium$retained = false;
			this.vertexBuffer.endDraw();
			this.vertexBuffer.endFrame();
			this.draws.clear();
			this.firstDrawIndexAfterBlur = Integer.MAX_VALUE;
			this.clearUnusedOversizedItemRenderers();
		}
		this.vanadium$retainedCache.invalidate();
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;prepare()V")
	)
	private void vanadium$replayOrPrepare(GuiRenderer self, Operation<Void> original) {
		this.vanadium$hitThisFrame = false;
		this.vanadium$retainThisFrame = false;
		if (HudPacer.reusing()) {
			if (this.vanadium$retained && HudPacer.usable()
					&& GuiRetainedFrameCache.drawsLive(this.draws, this.vertexBuffer)) {
				this.vanadium$hitThisFrame = true;
				return;
			}
			HudPacer.extractLate();
		}
		if (HudPacer.wantsKeep()) {
			vanadium$prepareAndKeep(self, original);
			return;
		}
		GuiFeatures features = GuiFeatures.get();
		boolean enabled = features.hudFrameCache
			&& HudPacer.COMPARES_FRAMES
			&& !HudPacer.isExtracting()
			&& features.layerIndexing
			&& this.vertexBuffer instanceof StagedVertexBufferRetainAccess
			&& RenderSystem.isOnRenderThread()
			&& !SharedConstants.DEBUG_SHUFFLE_UI_RENDERING_ORDER
			&& this.renderState.panoramaRenderState == null
			&& this.oversizedItemRenderers.isEmpty();

		if (enabled && this.vanadium$backoff.isPaused()) {
			enabled = false;
		}

		if (enabled && this.vanadium$retained) {
			WindowRenderState win = Minecraft.getInstance().gameRenderer.gameRenderState().windowRenderState;
			GuiItemBatchAccess batch = features.glintRateLimit && itemAtlas instanceof GuiItemBatchAccess access ? access : null;
			if (batch != null) batch.vanadium$beginItems();
			try {
				if (this.vanadium$retainedCache.matches(
						this.renderState, this.itemAtlas, this.draws, this.vertexBuffer, win, features)) {
					this.vanadium$hitThisFrame = true;
					this.vanadium$backoff.recordHit();
					return;
				}
			} finally {
				if (batch != null) batch.vanadium$endItems();
			}
		}
		// Any enabled non-hit frame is a miss: a failed match, and also frames with nothing retained
		// because the last capture() or finishCaptureAfterPrepare() failed (PiP screens such as the
		// inventory). Back off for 2 s when >75% of frames miss, avoiding match+capture overhead spikes.
		if (enabled && this.vanadium$backoff.recordMiss()) {
			enabled = false;
		}

		// Miss: fence and release any previously retained GPU buffers before rebuilding.
		vanadium$flushRetained();

		boolean candidate = false;
		if (enabled) {
			WindowRenderState win = Minecraft.getInstance().gameRenderer.gameRenderState().windowRenderState;
			candidate = this.vanadium$retainedCache.capture(this.renderState, this.itemAtlas, win, features);
			if (candidate) {
				this.vanadium$retainedCache.beginSlotRecording();
			}
		}
		try {
			original.call(self);
		} catch (Throwable t) {
			this.vanadium$retainedCache.invalidate();
			throw t;
		} finally {
			this.vanadium$retainedCache.endSlotRecording();
		}
		if (candidate && this.oversizedItemRenderers.isEmpty() && !this.draws.isEmpty()) {
			this.vanadium$retainThisFrame = this.vanadium$retainedCache.finishCaptureAfterPrepare(this.itemAtlas);
		} else if (candidate) {
			// Non-candidate frames are already invalid (flushRetained, or capture() rejected the frame).
			this.vanadium$retainedCache.invalidate();
		}
	}

	/** Builds the HUD normally and keeps its vertices until the pacer asks for a new one. */
	@Unique
	private void vanadium$prepareAndKeep(GuiRenderer self, Operation<Void> original) {
		vanadium$flushRetained();
		HudPacer.kept(false);
		boolean keep = this.vertexBuffer instanceof StagedVertexBufferRetainAccess
			&& RenderSystem.isOnRenderThread()
			&& !SharedConstants.DEBUG_SHUFFLE_UI_RENDERING_ORDER
			&& this.renderState.panoramaRenderState == null
			&& this.oversizedItemRenderers.isEmpty();
		original.call(self);
		this.vanadium$retainThisFrame = keep && !this.draws.isEmpty() && this.oversizedItemRenderers.isEmpty();
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/StagedVertexBuffer;upload()V")
	)
	private void vanadium$skipUploadOnHit(StagedVertexBuffer vb, Operation<Void> original) {
		if (this.vanadium$hitThisFrame) {
			return;
		}
		original.call(vb);
		if (this.vanadium$retainThisFrame) {
			if (vb instanceof StagedVertexBufferRetainAccess access && access.vanadium$hasLiveUploadedBuffer()) {
				// Mark retained immediately after upload succeeds so even an exception inside draw()
				// is cleanly flushed on the next frame, and fence the staging pool right away.
				this.vanadium$retained = true;
				access.vanadium$endStagingFrame();
				HudPacer.kept(true);
			} else {
				this.vanadium$retainThisFrame = false;
				this.vanadium$retainedCache.invalidate();
			}
		}
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/StagedVertexBuffer;endDraw()V")
	)
	private void vanadium$keepDrawOnRetain(StagedVertexBuffer vb, Operation<Void> original) {
		if (!this.vanadium$hitThisFrame && !this.vanadium$retainThisFrame) {
			original.call(vb);
		}
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/StagedVertexBuffer;endFrame()V")
	)
	private void vanadium$keepBuffersOnRetain(StagedVertexBuffer vb, Operation<Void> original) {
		if (!this.vanadium$hitThisFrame && !this.vanadium$retainThisFrame) {
			original.call(vb);
		}
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Ljava/util/List;clear()V")
	)
	private void vanadium$keepDrawListOnRetain(List<?> list, Operation<Void> original) {
		if (list == this.draws && (this.vanadium$hitThisFrame || this.vanadium$retainThisFrame)) {
			return;
		}
		original.call(list);
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/render/GuiRenderer;firstDrawIndexAfterBlur:I", opcode = 181 /* PUTFIELD */)
	)
	private void vanadium$keepBlurSplitOnRetain(GuiRenderer self, int value, Operation<Void> original) {
		if (!this.vanadium$hitThisFrame && !this.vanadium$retainThisFrame) {
			original.call(self, value);
		}
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;clearUnusedOversizedItemRenderers()V")
	)
	private void vanadium$commitRetainState(GuiRenderer self, Operation<Void> original) {
		if (this.vanadium$hitThisFrame || this.vanadium$retainThisFrame) {
			this.vanadium$retained = true;
			this.vanadium$hitThisFrame = false;
			this.vanadium$retainThisFrame = false;
			return;
		}
		original.call(self);
	}

	@Inject(method = "invalidateItemAtlas", at = @At("HEAD"))
	private void vanadium$flushOnAtlasInvalidate(CallbackInfo ci) {
		GuiRetainedFrameInvalidator.bump();
		vanadium$flushRetained();
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$flushOnClose(CallbackInfo ci) {
		HudPacer.forget();
		this.vanadium$retained = false;
		this.vanadium$hitThisFrame = false;
		this.vanadium$retainThisFrame = false;
		this.vanadium$retainedCache.invalidate();
	}
}
