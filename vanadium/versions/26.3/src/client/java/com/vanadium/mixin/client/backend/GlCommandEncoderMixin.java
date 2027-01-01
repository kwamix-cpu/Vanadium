package com.vanadium.mixin.client.backend;

import com.vanadium.core.render.GlVendor;
import com.vanadium.core.render.SubmitDepth;
import com.vanadium.render.backend.DispatchSettings;
import com.vanadium.render.backend.GlFrameWait;
import com.vanadium.render.backend.GlEncoderBridge;
import com.vanadium.render.backend.GlSharedFence;
import com.vanadium.render.backend.GlStateCache;
import com.vanadium.render.backend.GlTextureMipState;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.vanadium.render.backend.GlPassReuse;
import com.mojang.renderpearl.backend.opengl.GlCommandEncoder;
import com.mojang.renderpearl.backend.opengl.GlDevice;
import com.mojang.renderpearl.backend.opengl.GlRenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.ScissorState;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import com.mojang.renderpearl.backend.opengl.GlTransientMemory;
import java.util.Arrays;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.Platform;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import static org.lwjgl.opengl.GL31C.GL_UNIFORM_BUFFER;
import static org.lwjgl.opengl.GL32C.GL_SYNC_FLUSH_COMMANDS_BIT;
import static org.lwjgl.opengl.GL32C.GL_TIMEOUT_EXPIRED;
import static org.lwjgl.opengl.GL32C.GL_WAIT_FAILED;
import static org.lwjgl.opengl.GL40C.GL_DRAW_INDIRECT_BUFFER;

/**
 * 26.3 OpenGL command-encoder state cache, shared per-submit fences,
 * fence-poll coalescing, and per-encoder default {@code ScissorState} reuse.
 */
@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlCommandEncoder", priority = 500)
abstract class GlCommandEncoderMixin implements GlEncoderBridge {
	@Shadow @Final private long[] fences;
	@Shadow @Final private GlTransientMemory transientMemory;
	@Shadow private long currentSubmitIndex;
	@Unique private static final long VANADIUM$ZERO_POLL_COALESCE_NS = 50_000L;
	@Unique private static final boolean VANADIUM$DEFER_RETIREMENT = !"false".equalsIgnoreCase(System.getProperty("vanadium.gl.deferWait"));
	// One entry per fence slot; GlSubmitDepthMixin can grow the ring to SubmitDepth.MAX.
	@Unique private final long[] vanadium$zeroPollChecked = new long[SubmitDepth.MAX];
	@Unique private final long[] vanadium$zeroPollNs = new long[SubmitDepth.MAX];
	@Unique private boolean vanadium$deferRetirementArmed;
	@Unique private boolean vanadium$hasDeferredRetirement;
	@Unique private long vanadium$deferredWaitIndex;
	@Unique private long vanadium$externallyCompletedSubmit = -1L;
	@Unique private long vanadium$cachedFenceSubmitIndex = -1L;
	@Unique private GlSharedFence vanadium$cachedFence;
	@Unique private GlFrameWait vanadium$frameWait;
	@Unique private static long vanadium$mipGeneration;
	@Unique private static boolean vanadium$previouslyEnabled;
	@Unique private boolean vanadium$setupDispatch;
	@Unique private int vanadium$openPasses;
	@Unique private GlRenderPass vanadium$activePass;
	@Unique private GlRenderPass vanadium$parkedPass;
	@Unique private boolean vanadium$hadOpenPass;
	@Unique private ScissorState vanadium$lentDefaultScissor;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void vanadium$resetDispatchCache(CallbackInfo ci) {
		Arrays.fill(vanadium$zeroPollChecked, -1L);
		if (Platform.get() == Platform.WINDOWS && GlVendor.isAmdOrAtiVendor(GL11C.glGetString(GL11C.GL_VENDOR))) {
			vanadium$frameWait = new GlFrameWait(GL33C::glClientWaitSync, System::nanoTime);
		}
		GlStateCache.invalidateAll();
		vanadium$observeDispatch(DispatchSettings.refreshGlDispatch());
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$deletePendingFencesOnClose(CallbackInfo ci) {
		vanadium$deferRetirementArmed = false;
		vanadium$hasDeferredRetirement = false;
		vanadium$externallyCompletedSubmit = -1L;
		this.vanadium$cachedFence = null;
		this.vanadium$cachedFenceSubmitIndex = -1L;
		this.vanadium$parkedPass = null;
		this.vanadium$activePass = null;
		this.vanadium$lentDefaultScissor = null;
		this.vanadium$openPasses = 0;
		for (int i = 0; i < this.fences.length; i++) {
			long f = this.fences[i];
			if (f != 0L) {
				GL33C.glDeleteSync(f);
				this.fences[i] = 0L;
			}
		}
	}

	@Override
	public void vanadium$armDeferredRetirement() {
		if (VANADIUM$DEFER_RETIREMENT && RenderSystem.isOnRenderThread()) {
			vanadium$deferRetirementArmed = true;
		}
	}

	@Override
	public void vanadium$drainDeferredRetirement() {
		vanadium$deferRetirementArmed = false;
		vanadium$finishPendingRetirement();
	}

	@Unique
	private void vanadium$finishPendingRetirement() {
		if (!vanadium$hasDeferredRetirement) {
			return;
		}
		vanadium$hasDeferredRetirement = false;
		long waitIdx = vanadium$deferredWaitIndex;
		if (!awaitSubmit(waitIdx, -1L)) {
			throw new IllegalStateException("Failed to wait for frame completion");
		}
		transientMemory.rotate();
	}

	@Override
	public void vanadium$flushBeforeExternalPresent() {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
	}

	@Override
	public long vanadium$currentSubmitIndex() {
		return this.currentSubmitIndex;
	}

	@Override
	public void vanadium$markSubmitCompletedThrough(long submitIndex) {
		if (submitIndex < this.currentSubmitIndex && submitIndex > this.vanadium$externallyCompletedSubmit) {
			this.vanadium$externallyCompletedSubmit = submitIndex;
		}
	}

	@Inject(method = "submit", at = @At("HEAD"))
	private void vanadium$checkDispatchAtSubmit(CallbackInfo ci) {
		vanadium$finishPendingRetirement();
		Arrays.fill(vanadium$zeroPollChecked, -1L);
		GlStateCache.invalidateAll();
		vanadium$observeDispatch(DispatchSettings.refreshGlDispatch());
	}

	@WrapOperation(
		method = "submit",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/opengl/GlCommandEncoder;awaitSubmit(JJ)Z")
	)
	private boolean vanadium$deferMandatoryWaitInSubmit(GlCommandEncoder self, long submitIndex, long timeoutNs,
														Operation<Boolean> original) {
		if (vanadium$deferRetirementArmed && (timeoutNs == -1L || timeoutNs == Long.MAX_VALUE)) {
			vanadium$deferRetirementArmed = false;
			vanadium$hasDeferredRetirement = true;
			vanadium$deferredWaitIndex = submitIndex;
			return true;
		}
		vanadium$deferRetirementArmed = false;
		return original.call(self, submitIndex, timeoutNs);
	}

	@WrapOperation(
		method = "submit",
		at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/backend/opengl/GlTransientMemory;rotate()V")
	)
	private void vanadium$deferRotateWithWait(GlTransientMemory memory, Operation<Void> original) {
		if (vanadium$hasDeferredRetirement) {
			return;
		}
		original.call(memory);
	}

	@Inject(method = "transientMemory", at = @At("HEAD"), require = 0)
	private void vanadium$drainBeforeTransientMemory(CallbackInfoReturnable<?> cir) {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
	}

	@Inject(
		method = {
			"writeToBuffer", "copyToBuffer", "writeToTexture",
			"copyBufferToTexture", "copyTextureToBuffer", "copyTextureToTexture",
			"clearColorTexture", "clearDepthTexture", "clearColorAndDepthTextures", "presentTexture", "writeTimestamp"
		},
		at = @At("HEAD"),
		require = 0
	)
	private void vanadium$drainBeforeResourceUse(CallbackInfo ci) {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
	}

	@Override
	public boolean vanadium$awaitSubmit(long submitIndex, long timeoutNs) {
		return awaitSubmit(submitIndex, timeoutNs);
	}

	/**
	 * @author Vanadium
	 * @reason Shares one {@link GlSharedFence} per {@code currentSubmitIndex} on the render thread.
	 */
	@Overwrite
	public GpuFence createFence() {
		long idx = this.currentSubmitIndex;
		if (RenderSystem.isOnRenderThread()) {
			GlSharedFence cached = this.vanadium$cachedFence;
			if (cached != null && this.vanadium$cachedFenceSubmitIndex == idx) {
				return cached;
			}
			GlSharedFence fresh = new GlSharedFence(this, idx);
			this.vanadium$cachedFence = fresh;
			this.vanadium$cachedFenceSubmitIndex = idx;
			return fresh;
		}
		return new GlSharedFence(this, idx);
	}

	/**
	 * Also reset and refresh live shader ownership per pass: mods that set raw GL state or
	 * activate an Iris shader pack between passes take effect before the first draw, and the
	 * per-encoder pass-open tracking feeds the scissor reuse guard below.
	 *
	 * <p>26.3's frontend {@code FrontendCommandEncoder} throws "Close the existing render pass
	 * before creating a new one!" while {@code isInRenderPass} is set, so passes on one frontend
	 * encoder never overlap: by the time this backend method runs, the previous pass has run
	 * {@code submitRenderPass} and its lent default {@code ScissorState} is dead. A second frontend
	 * encoder sharing this backend instance sets {@code vanadium$hadOpenPass}, which forces the
	 * scissor redirect below to fall back to fresh allocations for the whole overlapping stretch.
	 */
	@Inject(method = "createRenderPass", at = @At("HEAD"))
	private void vanadium$invalidateCacheAtPass(CallbackInfoReturnable<?> cir) {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
		vanadium$hadOpenPass = vanadium$openPasses != 0;
		if (vanadium$hadOpenPass) vanadium$activePass = null;
		GlStateCache.invalidateAll();
		vanadium$observeDispatch(DispatchSettings.refreshGlDispatch());
	}

	@Inject(method = "createRenderPass", at = @At("RETURN"))
	private void vanadium$markPassOpened(CallbackInfoReturnable<?> cir) {
		vanadium$openPasses++;
	}

	/**
	 * Replaces {@code createRenderPass}'s per-pass {@code new ScissorState()} — the
	 * {@code GlRenderPass.defaultScissorState}, the remaining half of OpenGL's scissor state churn —
	 * with a per-encoder reusable instance. Vanilla immediately overwrites every field via
	 * {@code enable(renderArea)} right after allocation, and afterwards the state is read-only
	 * (read back by the constructor's {@code setFrom} and by {@code disableScissor}), so reuse is
	 * exact. The previous owner cannot observe the reuse: {@code vanadium$hadOpenPass} is only
	 * false when its pass already ran {@code submitRenderPass}.
	 */
	@Redirect(method = "createRenderPass",
		at = @At(value = "NEW", target = "Lcom/mojang/blaze3d/systems/ScissorState;"))
	private ScissorState vanadium$reuseDefaultScissor() {
		if (!vanadium$hadOpenPass && DispatchSettings.glDispatch() && RenderSystem.isOnRenderThread()) {
			ScissorState state = vanadium$lentDefaultScissor;
			if (state == null) {
				state = new ScissorState();
				vanadium$lentDefaultScissor = state;
			}
			return state;
		}
		// Overlapping open passes (a second frontend encoder sharing this backend): hand out
		// a private instance and drop the stale lend so it is never lent to two live passes.
		vanadium$lentDefaultScissor = null;
		return new ScissorState();
	}

	// Only recycle private backends. Discard the loan on overlapping frontend encoders.
	@Redirect(method = "createRenderPass",
		at = @At(value = "NEW", target = "com/mojang/renderpearl/backend/opengl/GlRenderPass"))
	private GlRenderPass vanadium$borrowPass(GlCommandEncoder encoder, GlDevice device,
			int colors, ScissorState scissor) {
		if (vanadium$hadOpenPass || !GlPassReuse.ENABLED || !DispatchSettings.glDispatch()
				|| !RenderSystem.isOnRenderThread()) {
			return new GlRenderPass(encoder, device, colors, scissor);
		}
		GlRenderPass pass = vanadium$parkedPass;
		vanadium$parkedPass = null;
		if ((Object) pass instanceof GlPassReuse reusable) {
			reusable.vanadium$begin(colors, scissor);
		} else {
			pass = new GlRenderPass(encoder, device, colors, scissor);
		}
		vanadium$activePass = pass;
		return pass;
	}

	@Inject(method = "submitRenderPass", at = @At("TAIL"))
	private void vanadium$onSubmitRenderPass(CallbackInfo ci) {
		GlRenderPass pass = vanadium$activePass;
		vanadium$activePass = null;
		if (vanadium$openPasses > 0 && --vanadium$openPasses == 0 && (Object) pass instanceof GlPassReuse reusable) {
			reusable.vanadium$clear();
			vanadium$parkedPass = pass;
		}
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates per-poll {@code CallbackInfoReturnable} allocations (~5 MB / 6s during
	 *         chunk streaming) while preserving exact vanilla fence semantics and coalescing
	 *         zero-timeout polls within {@link #VANADIUM$ZERO_POLL_COALESCE_NS}.
	 */
	@Overwrite
	public boolean awaitSubmit(long submitIndex, long timeoutNs) {
		if (GlSharedFence.retired(currentSubmitIndex, submitIndex, fences.length)) {
			return true;
		}
		if (submitIndex >= currentSubmitIndex) {
			if (timeoutNs == 0L) {
				return false;
			}
			throw new IllegalStateException("Cannot wait on a fence for the current submit");
		}
		int slot = (int) (submitIndex % fences.length);
		long fence = fences[slot];
		if (fence == 0L) {
			return true;
		}
		if (submitIndex <= vanadium$externallyCompletedSubmit) {
			GL33C.glDeleteSync(fence);
			fences[slot] = 0L;
			return true;
		}
		boolean coalesceZero = timeoutNs == 0L && DispatchSettings.glDispatch();
		long now = 0L;
		if (coalesceZero) {
			now = System.nanoTime();
			if (vanadium$zeroPollChecked[slot] == currentSubmitIndex
					&& now - vanadium$zeroPollNs[slot] < VANADIUM$ZERO_POLL_COALESCE_NS) {
				return false;
			}
		}
		int status = timeoutNs == -1L && vanadium$frameWait != null
				&& GlFrameWait.eligible(currentSubmitIndex, submitIndex, timeoutNs, VanadiumPacerRuntime.allowGlFrameProbe())
			? vanadium$frameWait.await(fence, timeoutNs)
			: GL33C.glClientWaitSync(fence, GL_SYNC_FLUSH_COMMANDS_BIT, timeoutNs);
		if (status == GL_TIMEOUT_EXPIRED) {
			if (coalesceZero) {
				vanadium$zeroPollChecked[slot] = currentSubmitIndex;
				vanadium$zeroPollNs[slot] = now;
			}
			return false;
		}
		if (status == GL_WAIT_FAILED) {
			throw new IllegalStateException("Failed to wait for frame completion: " + GlStateManager._getError());
		}
		GL33C.glDeleteSync(fence);
		fences[slot] = 0L;
		return true;
	}

	/**
	 * Invalidates cached GL state only when dispatch caching toggles. Disabled-mode sampler binds
	 * bypass {@link GlStateCache}, so the cache must also be reset when caching resumes.
	 */
	@Unique
	private void vanadium$observeDispatch(boolean enabled) {
		vanadium$setupDispatch = enabled;
		if (enabled != vanadium$previouslyEnabled) {
			if (!enabled) {
				vanadium$mipGeneration++;
			}
			GlStateCache.invalidateAll();
		}
		vanadium$previouslyEnabled = enabled;
	}

	@Unique
	private boolean vanadium$isSetupDispatchActive() {
		boolean enabled = vanadium$setupDispatch && DispatchSettings.glDispatch();
		if (enabled != vanadium$previouslyEnabled) {
			vanadium$observeDispatch(enabled);
		}
		return enabled;
	}

	@WrapOperation(method = "setupDraw", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/opengl/GL33C;glBindBufferRange(IIIJJ)V"))
	private void vanadium$bindSetupUniformBuffer(int target, int binding, int handle, long offset, long length,
			Operation<Void> original) {
		if (target == GL_UNIFORM_BUFFER) {
			if (vanadium$isSetupDispatchActive()) {
				GlStateCache.bindUniformBufferRange(binding, handle, offset, length);
				return;
			}
			GlStateCache.invalidateUniformBinding(binding);
		}
		original.call(target, binding, handle, offset, length);
	}

	@WrapOperation(method = "setupDraw", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/opengl/GL33C;glBindSampler(II)V"))
	private void vanadium$bindSampler(int unit, int sampler, Operation<Void> original) {
		if (vanadium$isSetupDispatchActive()) {
			GlStateCache.bindSampler(unit, sampler);
		} else {
			original.call(unit, sampler);
		}
	}

	@WrapOperation(method = "setupDraw", at = @At(value = "INVOKE",
		target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;_texParameter(III)V"), require = 2)
	private void vanadium$setMipParameter(int target, int parameter, int level, Operation<Void> original,
			@Local GlTexture texture) {
		if (vanadium$isSetupDispatchActive() && texture instanceof GlTextureMipState state) {
			long generation = vanadium$mipGeneration;
			if (!state.vanadium$hasMipParameter(parameter, level, generation)) {
				original.call(target, parameter, level);
				state.vanadium$recordMipParameter(parameter, level, generation);
			}
		} else {
			original.call(target, parameter, level);
		}
	}

	@WrapOperation(method = "executeDrawIndirect", at = @At(value = "INVOKE",
		target = "Lcom/mojang/renderpearl/backend/opengl/GlStateManager;_glBindBuffer(II)V"), require = 1)
	private void vanadium$bindDrawIndirectBuffer(int target, int handle, Operation<Void> original) {
		if (target == GL_DRAW_INDIRECT_BUFFER && DispatchSettings.glDispatch()) {
			GlStateCache.bindDrawIndirectBuffer(handle);
		} else {
			if (target == GL_DRAW_INDIRECT_BUFFER) {
				GlStateCache.invalidateDrawIndirect();
			}
			original.call(target, handle);
		}
	}

	@Redirect(method = "setupDraw", at = @At(value = "INVOKE",
		target = "Lcom/mojang/renderpearl/backend/opengl/GlProgram;getUniform(I)Lcom/mojang/renderpearl/backend/opengl/Uniform;"))
	private com.mojang.renderpearl.backend.opengl.Uniform vanadium$lookupBinding(
			com.mojang.renderpearl.backend.opengl.GlProgram program, int binding) {
		if (vanadium$isSetupDispatchActive() && program instanceof com.vanadium.render.backend.GlProgramSlots slots) {
			var entries = slots.vanadium$bindingSlots();
			if (entries != null && binding >= 0 && binding < entries.length) return entries[binding];
		}
		return program.getUniform(binding);
	}
}
