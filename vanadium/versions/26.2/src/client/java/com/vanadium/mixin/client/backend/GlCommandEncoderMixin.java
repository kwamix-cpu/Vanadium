package com.vanadium.mixin.client.backend;

import com.vanadium.core.render.GlVendor;
import com.vanadium.render.backend.DispatchSettings;
import com.vanadium.render.backend.GlEncoderBridge;
import com.vanadium.render.backend.GlFrameWait;
import com.vanadium.render.backend.GlRenderPassBridge;
import com.vanadium.render.backend.GlRenderPassPool;
import com.vanadium.render.backend.GlSharedFence;
import com.vanadium.render.backend.GlStateCache;
import com.vanadium.render.backend.GlTextureMipState;
import com.vanadium.render.backend.GlProgramBindings;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.opengl.GlCommandEncoder;
import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.opengl.GlProgram;
import com.mojang.blaze3d.opengl.GlRenderPass;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.opengl.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.ScissorState;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.Platform;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import static org.lwjgl.opengl.GL30C.GL_DRAW_FRAMEBUFFER;
import static org.lwjgl.opengl.GL31C.GL_UNIFORM_BUFFER;
import static org.lwjgl.opengl.GL32C.GL_SYNC_FLUSH_COMMANDS_BIT;
import static org.lwjgl.opengl.GL32C.GL_TIMEOUT_EXPIRED;
import static org.lwjgl.opengl.GL32C.GL_WAIT_FAILED;
import static org.lwjgl.opengl.GL40C.GL_DRAW_INDIRECT_BUFFER;

@Mixin(targets = "com.mojang.blaze3d.opengl.GlCommandEncoder")
abstract class GlCommandEncoderMixin implements GlEncoderBridge, GlRenderPassBridge.EncoderPool {
	@Shadow @Final private long[] fences;
	@Shadow private long currentSubmitIndex;
	@Unique private static final long VANADIUM$ZERO_POLL_COALESCE_NS = 50_000L;
	// One entry per fence slot; GlSubmitDepthMixin can grow the ring to three.
	@Unique private final long[] vanadium$zeroPollChecked = {-1L, -1L, -1L};
	@Unique private final long[] vanadium$zeroPollNs = {0L, 0L, 0L};
	@Unique private long vanadium$cachedFenceSubmitIndex = -1L;
	@Unique private GlSharedFence vanadium$cachedFence;
	@Unique private GlFrameWait vanadium$frameWait;
	@Unique private static long vanadium$mipGeneration;
	@Unique private static boolean vanadium$previouslyEnabled;
	@Unique private Object vanadium$drawBuffersPass;
	@Unique private int vanadium$drawFramebuffer;
	@Shadow private GlProgram lastProgram;
	@Unique private GlProgramBindings vanadium$bindings;
	@Unique private boolean vanadium$setupDispatch;
	@Unique private Object vanadium$setupPass;
	@Unique private boolean vanadium$passOpen;
	@Unique private boolean vanadium$hadOpenPass;
	@Unique private ScissorState vanadium$lentDefaultScissor;
	/** One closed pass parked with its pooled storage, reinitialized by the next non-overlapping pass. */
	@Unique private GlRenderPass vanadium$pooledRenderPass;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void vanadium$resetDispatchCache(CallbackInfo ci) {
		if (Platform.get() == Platform.WINDOWS && GlVendor.isAmdOrAtiVendor(GL11C.glGetString(GL11C.GL_VENDOR))) {
			vanadium$frameWait = new GlFrameWait(GlStateManager::_glClientWaitSync, System::nanoTime);
		}
		GlStateCache.invalidateAll();
		GlRenderPassPool.clearTextureCache();
		vanadium$observeDispatch(DispatchSettings.refreshGlDispatch());
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$deletePendingFencesOnClose(CallbackInfo ci) {
		GlRenderPass parked = this.vanadium$pooledRenderPass;
		if (parked != null) {
			this.vanadium$pooledRenderPass = null;
			if ((Object) parked instanceof GlRenderPassPool.Releasable releasable) {
				releasable.vanadium$releasePassStorage();
			}
		}
		this.vanadium$cachedFence = null;
		this.vanadium$cachedFenceSubmitIndex = -1L;
		for (int i = 0; i < this.fences.length; i++) {
			long f = this.fences[i];
			if (f != 0L) {
				GL33C.glDeleteSync(f);
				this.fences[i] = 0L;
			}
		}
	}

	@Inject(method = "submit", at = @At("HEAD"))
	private void vanadium$checkDispatchAtSubmit(CallbackInfo ci) {
		Arrays.fill(vanadium$zeroPollChecked, -1L);
		vanadium$drawBuffersPass = null;
		vanadium$setupPass = null;
		// Reset per-frame so any raw GL calls made by third-party mods between frames never linger.
		GlStateCache.invalidateAll();
		vanadium$observeDispatch(DispatchSettings.refreshGlDispatch());
	}

	@Override
	public boolean vanadium$awaitSubmit(long submitIndex, long timeoutNs) {
		return awaitSubmit(submitIndex, timeoutNs);
	}

	@Override
	public boolean vanadium$parkRenderPass(GlRenderPass pass) {
		if (this.vanadium$pooledRenderPass != null || this.vanadium$hadOpenPass
			|| !DispatchSettings.glDispatch() || !RenderSystem.isOnRenderThread()) {
			return false;
		}
		this.vanadium$pooledRenderPass = pass;
		return true;
	}

	/**
	 * Reuses the parked pass instead of allocating a {@code GlRenderPass}. Passes on one encoder
	 * never overlap ({@code vanadium$hadOpenPass} covers a second frontend sharing this backend),
	 * so the parked pass has finished closing before it is handed out again.
	 */
	@Redirect(method = "createRenderPass",
		at = @At(value = "NEW", target = "com/mojang/blaze3d/opengl/GlRenderPass"))
	private GlRenderPass vanadium$reusePooledGlRenderPass(
		GlCommandEncoder enc,
		GlDevice dev,
		boolean hasDepthTexture,
		int colorAttachmentCount,
		ScissorState defaultScissorState
	) {
		GlRenderPass pooled = this.vanadium$pooledRenderPass;
		if (pooled != null && !this.vanadium$hadOpenPass
			&& DispatchSettings.glDispatch() && RenderSystem.isOnRenderThread()) {
			this.vanadium$pooledRenderPass = null;
			if ((Object) pooled instanceof GlRenderPassBridge bridge
				&& bridge.vanadium$tryReinit(enc, dev, hasDepthTexture, colorAttachmentCount, defaultScissorState)) {
				return pooled;
			}
			if ((Object) pooled instanceof GlRenderPassPool.Releasable releasable) {
				releasable.vanadium$releasePassStorage();
			}
		}
		return new GlRenderPass(enc, dev, hasDepthTexture, colorAttachmentCount, defaultScissorState);
	}

	/**
	 * @author Vanadium
	 * @reason Shares one {@link GlSharedFence} per {@code currentSubmitIndex} on the render thread
	 *         across all {@code StagedVertexBuffer$GpuBufferPool.endFrame()} and ring-buffer calls.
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

	@Inject(method = "trySetup", at = @At("HEAD"))
	private void vanadium$checkDispatch(@Coerce Object pass, Collection<String> dynamicUniforms,
			CallbackInfoReturnable<Boolean> ci) {
		boolean enabled = DispatchSettings.glDispatch();
		vanadium$setupDispatch = enabled;
		vanadium$setupPass = pass;
		vanadium$observeDispatch(enabled);
	}

	@Inject(method = "trySetup", at = @At("RETURN"))
	private void vanadium$clearSetupPass(CallbackInfoReturnable<Boolean> cir) {
		vanadium$setupPass = null;
		if (vanadium$bindings != null) {
			vanadium$bindings.all.resetReusable();
			vanadium$bindings.textures.resetReusable();
			vanadium$bindings = null;
		}
	}

	/**
	 * Also reset and refresh live shader ownership per pass: mods that set raw GL state or
	 * activate an Iris shader pack between passes take effect before the first draw.
	 *
	 * <p>Vanilla's frontend {@code CommandEncoder} throws "Close the existing render pass before
	 * creating a new one!" while {@code isInRenderPass} is set, so passes on one encoder never
	 * overlap: by the time this backend method runs, the previous pass has run
	 * {@code submitRenderPass} and its lent default {@code ScissorState} is dead. A second frontend
	 * {@code CommandEncoder} sharing this backend instance (GlDevice caches it) sets
	 * {@code vanadium$hadOpenPass}, which forces the scissor redirect below to fall back to fresh
	 * allocations for the whole overlapping stretch.
	 */
	@Inject(method = "createRenderPass", at = @At("HEAD"))
	private void vanadium$invalidateCacheAtPass(CallbackInfoReturnable<?> cir) {
		vanadium$hadOpenPass = vanadium$passOpen;
		vanadium$passOpen = true;
		GlStateCache.invalidateAll();
		vanadium$observeDispatch(DispatchSettings.refreshGlDispatch());
	}

	/**
	 * Replaces {@code createRenderPass}'s per-pass {@code new ScissorState()} — the
	 * {@code GlRenderPass.defaultScissorState}, the remaining half of OpenGL's ScissorState churn —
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
		// Overlapping open passes (a second frontend CommandEncoder sharing this backend): hand out
		// a private instance and drop the stale lend so it is never lent to two live passes.
		vanadium$lentDefaultScissor = null;
		return new ScissorState();
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates per-poll {@code CallbackInfoReturnable} allocations (~12 MB / 5s) while
	 *         coalescing zero-timeout polls within 50 us.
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
		boolean coalesceZero = timeoutNs == 0L && DispatchSettings.glDispatch();
		long now = 0L;
		if (coalesceZero) {
			now = System.nanoTime();
			if (vanadium$zeroPollChecked[slot] == currentSubmitIndex
					&& now - vanadium$zeroPollNs[slot] < VANADIUM$ZERO_POLL_COALESCE_NS) {
				return false;
			}
		}
		int status = timeoutNs == Long.MAX_VALUE && vanadium$frameWait != null
				&& GlFrameWait.eligible(currentSubmitIndex, submitIndex, timeoutNs, VanadiumPacerRuntime.allowGlFrameProbe())
			? vanadium$frameWait.await(fence)
			: GlStateManager._glClientWaitSync(fence, GL_SYNC_FLUSH_COMMANDS_BIT, timeoutNs);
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
	 * Invalidates cached GL state only when dispatch caching toggles. While disabled, nothing reads
	 * {@link GlStateCache} (every reader is gated on dispatch), so per-draw invalidation is wasted;
	 * invalidating on both transitions guarantees a clean cache whenever caching resumes.
	 */
	@Unique
	private void vanadium$observeDispatch(boolean enabled) {
		if (enabled != vanadium$previouslyEnabled) {
			if (!enabled) {
				vanadium$mipGeneration++;
			}
			vanadium$drawBuffersPass = null;
			GlStateCache.invalidateAll();
		}
		vanadium$previouslyEnabled = enabled;
	}

	@Redirect(method = "trySetup", at = @At(value = "INVOKE", ordinal = 1,
		target = "Ljava/util/Map;entrySet()Ljava/util/Set;"))
	private Set<Map.Entry<String, Uniform>> vanadium$skipCleanUniformBuffers(Map<String, Uniform> uniforms,
			@Local(index = 5) boolean programChanged) {
		vanadium$bindings = null;
		if (!vanadium$setupDispatch || SharedConstants.IS_RUNNING_IN_IDE) return uniforms.entrySet();
		if (!(lastProgram instanceof GlProgramBindings.Owner owner)) return uniforms.entrySet();
		GlProgramBindings plan = owner.vanadium$bindings(uniforms);
		vanadium$bindings = plan;
		return programChanged || !(vanadium$setupPass instanceof DispatchSettings.GlUniformState state)
				|| state.vanadium$hasDirtyUniforms(plan.uniformBufferMask) ? plan.all : plan.textures;
	}

	@Redirect(method = "trySetup", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/opengl/GlStateManager;_glUniform1i(II)V"), require = 2)
	private void vanadium$assignSampler(int location, int unit) {
		GlProgramBindings plan = vanadium$bindings;
		int generation = GlStateCache.vaoCacheGeneration();
		if (plan == null || !plan.assigned(location, unit, generation)) {
			GlStateManager._glUniform1i(location, unit);
			if (plan != null) plan.assign(location, unit, generation);
		}
	}

	@Redirect(method = "applyPipelineState", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/opengl/GlConst;toGl(Lcom/mojang/blaze3d/platform/BlendFactor;)I"))
	private int vanadium$BlendFactor(com.mojang.blaze3d.platform.BlendFactor state) {
		return GlProgramBindings.FACTOR[state.ordinal()];
	}

	@Redirect(method = "applyPipelineState", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/opengl/GlConst;toGl(Lcom/mojang/blaze3d/platform/BlendOp;)I"))
	private int vanadium$BlendOp(com.mojang.blaze3d.platform.BlendOp state) {
		return GlProgramBindings.BLEND[state.ordinal()];
	}

	@Redirect(method = "applyPipelineState", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/opengl/GlConst;toGl(Lcom/mojang/blaze3d/platform/PolygonMode;)I"))
	private int vanadium$PolygonMode(com.mojang.blaze3d.platform.PolygonMode state) {
		return GlProgramBindings.POLYGON[state.ordinal()];
	}

	@Redirect(method = "applyPipelineState", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/opengl/GlConst;toGl(Lcom/mojang/blaze3d/platform/CompareOp;)I"))
	private int vanadium$CompareOp(com.mojang.blaze3d.platform.CompareOp state) {
		return GlProgramBindings.COMPARE[state.ordinal()];
	}

	@WrapOperation(method = "trySetup", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/opengl/GlStateManager;_texParameter(III)V"), require = 2)
	private void vanadium$setMipParameter(int target, int parameter, int level, Operation<Void> original,
			@Local(index = 24) GlTexture texture) {
		if (vanadium$setupDispatch && texture instanceof GlTextureMipState state) {
			long generation = vanadium$mipGeneration;
			if (!state.vanadium$hasMipParameter(parameter, level, generation)) {
				original.call(target, parameter, level);
				state.vanadium$recordMipParameter(parameter, level, generation);
			}
		} else {
			original.call(target, parameter, level);
		}
	}

	@WrapOperation(method = "trySetup", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/opengl/GL33C;glBindSampler(II)V"))
	private void vanadium$bindSampler(int unit, int sampler, Operation<Void> original) {
		if (vanadium$setupDispatch) {
			GlStateCache.bindSampler(unit, sampler);
		} else {
			original.call(unit, sampler);
		}
	}

	@WrapOperation(method = "trySetup", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/opengl/GL33C;glBindBufferRange(IIIJJ)V"))
	private void vanadium$bindSetupUniformBuffer(int target, int binding, int handle, long offset, long length,
			Operation<Void> original) {
		vanadium$bindUniformBufferRange(target, binding, handle, offset, length, original, vanadium$setupDispatch);
	}

	@WrapOperation(method = "lambda$executeDrawMultiple$0", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/opengl/GL33C;glBindBufferRange(IIIJJ)V"))
	private static void vanadium$bindBatchUniformBuffer(int target, int binding, int handle, long offset, long length,
			Operation<Void> original) {
		vanadium$bindUniformBufferRange(target, binding, handle, offset, length, original, DispatchSettings.glDispatch());
	}

	@Unique
	private static void vanadium$bindUniformBufferRange(int target, int binding, int handle, long offset, long length,
			Operation<Void> original, boolean enabled) {
		if (target == GL_UNIFORM_BUFFER) {
			if (enabled) {
				GlStateCache.bindUniformBufferRange(binding, handle, offset, length);
				return;
			}
			GlStateCache.invalidateUniformBinding(binding);
		}
		original.call(target, binding, handle, offset, length);
	}

	@WrapOperation(method = "executeDrawIndirect", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/opengl/GlStateManager;_glBindBuffer(II)V"), require = 2)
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

	// The HUD alternates pipelines per draw and vanilla re-binds the element array on every
	// indexed draw with a raw uncached glBindBuffer. The binding is VAO-scoped state and all VAO
	// binds are tracked, so skip when the same element buffer is already bound on this VAO.
	@WrapOperation(method = {"executeDraws", "drawFromBuffers"}, at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/opengl/GlStateManager;_glBindBuffer(II)V"))
	private void vanadium$skipRedundantElementArrayBind(int target, int handle, Operation<Void> original) {
		if (target == GL30C.GL_ELEMENT_ARRAY_BUFFER && DispatchSettings.glDispatch()
			&& GlStateCache.isElementArrayBufferBound(handle)) {
			return;
		}
		original.call(target, handle);
	}

	@Inject(method = "trySetup", at = @At(value = "INVOKE",
		target = "Ljava/util/Set;clear()V", shift = At.Shift.AFTER), cancellable = true)
	private void vanadium$setDrawBuffers(@Coerce Object pass, Collection<String> dynamicUniforms,
			CallbackInfoReturnable<Boolean> cir) {
		if (!vanadium$setupDispatch || !(pass instanceof GlStateCache.RenderPassState state)) {
			return;
		}
		int[] buffers = GlStateCache.drawBuffers(state.vanadium$colorAttachmentCount());
		if (buffers == null) {
			return;
		}
		int framebuffer = GlStateManager.getFrameBuffer(GL_DRAW_FRAMEBUFFER);
		if (pass != vanadium$drawBuffersPass || framebuffer != vanadium$drawFramebuffer) {
			GL33C.glDrawBuffers(buffers);
			vanadium$drawBuffersPass = pass;
			vanadium$drawFramebuffer = framebuffer;
		}
		state.vanadium$applyScissor();
		cir.setReturnValue(true);
	}

	@Inject(method = "submitRenderPass", at = @At("HEAD"))
	private void vanadium$onSubmitRenderPass(CallbackInfo ci) {
		vanadium$drawBuffersPass = null;
		vanadium$setupPass = null;
		vanadium$passOpen = false;
	}

	@Inject(method = "clearDepthTexture", at = @At("HEAD"))
	private void vanadium$invalidateDrawBuffers(CallbackInfo ci) {
		vanadium$drawBuffersPass = null;
	}
}
