package com.gauntlet.mixin.client.gui;

import com.gauntlet.render.gui.GuiFeatures;
import com.gauntlet.render.gui.GuiItemBatchAccess;
import com.gauntlet.render.gui.GuiRetainedFrameCache;
import com.gauntlet.render.gui.GuiRetainedFrameInvalidator;
import com.gauntlet.render.gui.HudPacer;
import com.gauntlet.render.gui.StagedVertexBufferRetainAccess;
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

	@Unique private final GuiRetainedFrameCache gauntlet$retainedCache = new GuiRetainedFrameCache();
	@Unique private boolean gauntlet$retained;
	@Unique private boolean gauntlet$hitThisFrame;
	@Unique private boolean gauntlet$retainThisFrame;
	@Unique private final GuiRetainedFrameCache.Backoff gauntlet$backoff = new GuiRetainedFrameCache.Backoff();

	@Unique
	private void gauntlet$flushRetained() {
		if (this.gauntlet$retained) {
			this.gauntlet$retained = false;
			this.vertexBuffer.endDraw();
			this.vertexBuffer.endFrame();
			this.draws.clear();
			this.firstDrawIndexAfterBlur = Integer.MAX_VALUE;
			this.clearUnusedOversizedItemRenderers();
		}
		this.gauntlet$retainedCache.invalidate();
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;prepare()V")
	)
	private void gauntlet$replayOrPrepare(GuiRenderer self, Operation<Void> original) {
		this.gauntlet$hitThisFrame = false;
		this.gauntlet$retainThisFrame = false;
		if (HudPacer.reusing()) {
			if (this.gauntlet$retained && HudPacer.usable()
					&& GuiRetainedFrameCache.drawsLive(this.draws, this.vertexBuffer)) {
				this.gauntlet$hitThisFrame = true;
				return;
			}
			HudPacer.extractLate();
		}
		if (HudPacer.wantsKeep()) {
			gauntlet$prepareAndKeep(self, original);
			return;
		}
		GuiFeatures features = GuiFeatures.get();
		boolean enabled = features.hudFrameCache
			&& features.layerIndexing
			&& this.vertexBuffer instanceof StagedVertexBufferRetainAccess
			&& RenderSystem.isOnRenderThread()
			&& !SharedConstants.DEBUG_SHUFFLE_UI_RENDERING_ORDER
			&& this.renderState.panoramaRenderState == null
			&& this.oversizedItemRenderers.isEmpty();

		if (enabled && this.gauntlet$backoff.isPaused()) {
			enabled = false;
		}

		if (enabled && this.gauntlet$retained) {
			WindowRenderState win = Minecraft.getInstance().gameRenderer.gameRenderState().windowRenderState;
			GuiItemBatchAccess batch = features.glintRateLimit && itemAtlas instanceof GuiItemBatchAccess access ? access : null;
			if (batch != null) batch.gauntlet$beginItems();
			try {
				if (this.gauntlet$retainedCache.matches(
						this.renderState, this.itemAtlas, this.draws, this.vertexBuffer, win, features)) {
					this.gauntlet$hitThisFrame = true;
					this.gauntlet$backoff.recordHit();
					return;
				}
			} finally {
				if (batch != null) batch.gauntlet$endItems();
			}
		}
		// Any enabled non-hit frame is a miss: a failed match, and also frames with nothing retained
		// because the last capture() or finishCaptureAfterPrepare() failed (PiP screens such as the
		// inventory). Back off for 2 s when >75% of frames miss, avoiding match+capture overhead spikes.
		if (enabled && this.gauntlet$backoff.recordMiss()) {
			enabled = false;
		}

		// Miss: fence and release any previously retained GPU buffers before rebuilding.
		gauntlet$flushRetained();

		boolean candidate = false;
		if (enabled) {
			WindowRenderState win = Minecraft.getInstance().gameRenderer.gameRenderState().windowRenderState;
			candidate = this.gauntlet$retainedCache.capture(this.renderState, this.itemAtlas, win, features);
			if (candidate) {
				this.gauntlet$retainedCache.beginSlotRecording();
			}
		}
		try {
			original.call(self);
		} catch (Throwable t) {
			this.gauntlet$retainedCache.invalidate();
			throw t;
		} finally {
			this.gauntlet$retainedCache.endSlotRecording();
		}
		if (candidate && this.oversizedItemRenderers.isEmpty() && !this.draws.isEmpty()) {
			this.gauntlet$retainThisFrame = this.gauntlet$retainedCache.finishCaptureAfterPrepare(this.itemAtlas);
		} else if (candidate) {
			// Non-candidate frames are already invalid (flushRetained, or capture() rejected the frame).
			this.gauntlet$retainedCache.invalidate();
		}
	}

	/** Builds the HUD normally and keeps its vertices until the pacer asks for a new one. */
	@Unique
	private void gauntlet$prepareAndKeep(GuiRenderer self, Operation<Void> original) {
		gauntlet$flushRetained();
		HudPacer.kept(false);
		boolean keep = this.vertexBuffer instanceof StagedVertexBufferRetainAccess
			&& RenderSystem.isOnRenderThread()
			&& !SharedConstants.DEBUG_SHUFFLE_UI_RENDERING_ORDER
			&& this.renderState.panoramaRenderState == null
			&& this.oversizedItemRenderers.isEmpty();
		original.call(self);
		this.gauntlet$retainThisFrame = keep && !this.draws.isEmpty() && this.oversizedItemRenderers.isEmpty();
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/StagedVertexBuffer;upload()V")
	)
	private void gauntlet$skipUploadOnHit(StagedVertexBuffer vb, Operation<Void> original) {
		if (this.gauntlet$hitThisFrame) {
			return;
		}
		original.call(vb);
		if (this.gauntlet$retainThisFrame) {
			if (vb instanceof StagedVertexBufferRetainAccess access && access.gauntlet$hasLiveUploadedBuffer()) {
				// Mark retained immediately after upload succeeds so even an exception inside draw()
				// is cleanly flushed on the next frame, and fence the staging pool right away.
				this.gauntlet$retained = true;
				access.gauntlet$endStagingFrame();
				HudPacer.kept(true);
			} else {
				this.gauntlet$retainThisFrame = false;
				this.gauntlet$retainedCache.invalidate();
			}
		}
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/StagedVertexBuffer;endDraw()V")
	)
	private void gauntlet$keepDrawOnRetain(StagedVertexBuffer vb, Operation<Void> original) {
		if (!this.gauntlet$hitThisFrame && !this.gauntlet$retainThisFrame) {
			original.call(vb);
		}
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/StagedVertexBuffer;endFrame()V")
	)
	private void gauntlet$keepBuffersOnRetain(StagedVertexBuffer vb, Operation<Void> original) {
		if (!this.gauntlet$hitThisFrame && !this.gauntlet$retainThisFrame) {
			original.call(vb);
		}
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Ljava/util/List;clear()V")
	)
	private void gauntlet$keepDrawListOnRetain(List<?> list, Operation<Void> original) {
		if (list == this.draws && (this.gauntlet$hitThisFrame || this.gauntlet$retainThisFrame)) {
			return;
		}
		original.call(list);
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/render/GuiRenderer;firstDrawIndexAfterBlur:I", opcode = 181 /* PUTFIELD */)
	)
	private void gauntlet$keepBlurSplitOnRetain(GuiRenderer self, int value, Operation<Void> original) {
		if (!this.gauntlet$hitThisFrame && !this.gauntlet$retainThisFrame) {
			original.call(self, value);
		}
	}

	@WrapOperation(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;clearUnusedOversizedItemRenderers()V")
	)
	private void gauntlet$commitRetainState(GuiRenderer self, Operation<Void> original) {
		if (this.gauntlet$hitThisFrame || this.gauntlet$retainThisFrame) {
			this.gauntlet$retained = true;
			this.gauntlet$hitThisFrame = false;
			this.gauntlet$retainThisFrame = false;
			return;
		}
		original.call(self);
	}

	@Inject(method = "invalidateItemAtlas", at = @At("HEAD"))
	private void gauntlet$flushOnAtlasInvalidate(CallbackInfo ci) {
		GuiRetainedFrameInvalidator.bump();
		gauntlet$flushRetained();
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void gauntlet$flushOnClose(CallbackInfo ci) {
		HudPacer.forget();
		this.gauntlet$retained = false;
		this.gauntlet$hitThisFrame = false;
		this.gauntlet$retainThisFrame = false;
		this.gauntlet$retainedCache.invalidate();
	}
}
