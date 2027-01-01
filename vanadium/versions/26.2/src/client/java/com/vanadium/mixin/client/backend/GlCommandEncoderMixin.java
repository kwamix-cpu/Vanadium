package com.vanadium.mixin.client.backend;

import com.vanadium.core.render.GlVendor;
import com.vanadium.core.render.SubmitDepth;
import com.vanadium.platform.RenderPlatform;
import com.vanadium.render.backend.DispatchSettings;
import com.vanadium.render.backend.GlDxgiAsyncPresenter;
import com.vanadium.render.backend.GlEncoderBridge;
import com.vanadium.render.backend.GlFrameWait;
import com.vanadium.render.backend.GlRenderPassBridge;
import com.vanadium.render.backend.GlRenderPassPool;
import com.vanadium.render.backend.GlSharedFence;
import com.vanadium.render.backend.GlStateCache;
import com.vanadium.render.backend.GlTextureMipState;
import com.vanadium.render.backend.GlProgramBindings;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.vanadium.render.pacing.FrameStallDiagnostics;
import com.vanadium.visuals.VisualsRuntime;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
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
import com.mojang.blaze3d.opengl.GlTransientMemory;
import com.mojang.blaze3d.opengl.Uniform;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderPassDescriptor;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.ScissorState;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.joml.Vector4fc;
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

@Mixin(targets = "com.mojang.blaze3d.opengl.GlCommandEncoder", priority = 500)
abstract class GlCommandEncoderMixin implements GlEncoderBridge, GlRenderPassBridge.EncoderPool {
	@Shadow @Final private long[] fences;
	@Shadow @Final private GlTransientMemory transientMemory;
	@Shadow private long currentSubmitIndex;
	@Shadow private RenderPipeline lastPipeline;
	@Shadow public abstract void clearColorTexture(GpuTexture texture, Vector4fc color);
	@Shadow public abstract void clearDepthTexture(GpuTexture texture, double depth);
	@Shadow public abstract void clearColorAndDepthTextures(GpuTexture colorTex, Vector4fc color, GpuTexture depthTex, double depth);
	@Unique private static final boolean VANADIUM$DIAG_GL = Boolean.getBoolean("vanadium.diag.gl");
	@Unique private static final boolean VANADIUM$DEFER_RETIREMENT = !"false".equals(System.getProperty("vanadium.gl.deferWait"));
	@Unique private static final boolean VANADIUM$PASS_CONTINUITY = !"false".equals(System.getProperty("vanadium.gl.passContinuity"));
	@Unique private static final boolean VANADIUM$COALESCE_CLEARS = !"false".equals(System.getProperty("vanadium.gl.coalesceClears"));
	@Unique private static final boolean VANADIUM$CLEAN_SETUP = !"false".equals(System.getProperty("vanadium.gl.cleanSetup"));
	@Unique private static final long VANADIUM$ZERO_POLL_COALESCE_NS = 50_000L;
	@Unique private boolean vanadium$deferredFboUnbind;
	@Unique private int vanadium$deferredFboId;
	@Unique private GpuTexture vanadium$pendingClearColorTex;
	@Unique private float vanadium$pendingClearR;
	@Unique private float vanadium$pendingClearG;
	@Unique private float vanadium$pendingClearB;
	@Unique private float vanadium$pendingClearA;
	@Unique private GpuTexture vanadium$pendingClearDepthTex;
	@Unique private double vanadium$pendingClearDepth;
	@Unique private boolean vanadium$flushingClears;
	@Unique private boolean vanadium$foldClearColor;
	@Unique private float vanadium$foldClearR;
	@Unique private float vanadium$foldClearG;
	@Unique private float vanadium$foldClearB;
	@Unique private float vanadium$foldClearA;
	@Unique private boolean vanadium$foldClearDepth;
	@Unique private double vanadium$foldClearDepthVal;
	@Unique private Object vanadium$cleanPass;
	@Unique private Object vanadium$cleanPipeline;
	@Unique private int vanadium$cleanRevision = -1;
	@Unique private int vanadium$cleanFramebuffer = -1;
	@Unique private int vanadium$cleanBatchUboEpoch = -1;
	@Unique private static int vanadium$batchUboEpoch;
	@Unique private boolean vanadium$deferRetirementArmed;
	@Unique private boolean vanadium$hasDeferredRetirement;
	@Unique private long vanadium$deferredWaitIndex;
	@Unique private boolean vanadium$retiringFrame;
	@Unique private long vanadium$externallyCompletedSubmit = -1L;
	@Unique private int[] vanadium$glTsQueries;
	@Unique private final long[] vanadium$glTsSubmit = {-1L, -1L, -1L, -1L};
	@Unique private final boolean[] vanadium$glTsEnd = new boolean[4];
	@Unique private boolean vanadium$glTsStartWritten;
	@Unique private long vanadium$glLastEndNs;
	@Unique private long vanadium$glLastRetired = Long.MIN_VALUE;
	@Unique private long vanadium$glDiagLastReportNs;
	@Unique private long vanadium$glDiagFrames;
	@Unique private long vanadium$glDiagWaitNs;
	@Unique private long vanadium$glDiagSwapNs;
	@Unique private long vanadium$glDiagGpuNs;
	@Unique private long vanadium$glDiagIdleNs;
	@Unique private long vanadium$glDiagIdleHits;
	@Unique private long vanadium$glDiagSamples;
	@Unique private long vanadium$glSubmitStartNs;
	// One entry per fence slot; GlSubmitDepthMixin can grow the ring up to SubmitDepth.MAX.
	@Unique private final long[] vanadium$zeroPollChecked = new long[SubmitDepth.MAX];
	@Unique private final long[] vanadium$zeroPollNs = new long[SubmitDepth.MAX];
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
		Arrays.fill(vanadium$zeroPollChecked, -1L);
		if (Platform.get() == Platform.WINDOWS && GlVendor.isAmdOrAtiVendor(GL11C.glGetString(GL11C.GL_VENDOR))) {
			vanadium$frameWait = new GlFrameWait(GlStateManager::_glClientWaitSync, System::nanoTime);
		}
		if (VANADIUM$DIAG_GL) {
			vanadium$glTsQueries = new int[8];
			org.lwjgl.opengl.GL15C.glGenQueries(vanadium$glTsQueries);
		}
		GlStateCache.invalidateAll();
		GlRenderPassPool.clearTextureCache();
		vanadium$observeDispatch(DispatchSettings.refreshGlDispatch());
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$deletePendingFencesOnClose(CallbackInfo ci) {
		if (vanadium$frameWait != null && (VANADIUM$DIAG_GL || System.getProperty("vanadium.bench.runId") != null)) {
			org.slf4j.LoggerFactory.getLogger("Vanadium/GlDiag").info("Native swap backoffs={}, early retirement frames={}",
				vanadium$frameWait.backoffs(), vanadium$frameWait.earlyFrames());
		}
		vanadium$deferRetirementArmed = false;
		vanadium$hasDeferredRetirement = false;
		vanadium$externallyCompletedSubmit = -1L;
		vanadium$pendingClearColorTex = null;
		vanadium$pendingClearDepthTex = null;
		vanadium$deferredFboUnbind = false;
		vanadium$cleanPass = null;
		vanadium$cleanPipeline = null;
		GlRenderPass parked = this.vanadium$pooledRenderPass;
		if (parked != null) {
			this.vanadium$pooledRenderPass = null;
			if ((Object) parked instanceof GlRenderPassPool.Releasable releasable) {
				releasable.vanadium$releasePassStorage();
			}
		}
		this.vanadium$cachedFence = null;
		this.vanadium$cachedFenceSubmitIndex = -1L;
		if (this.vanadium$glTsQueries != null) {
			org.lwjgl.opengl.GL15C.glDeleteQueries(this.vanadium$glTsQueries);
			this.vanadium$glTsQueries = null;
		}
		for (int i = 0; i < this.fences.length; i++) {
			long f = this.fences[i];
			if (f != 0L) {
				GL33C.glDeleteSync(f);
				this.fences[i] = 0L;
			}
		}
	}

	@Override
	public GlFrameWait vanadium$nativeFrameWait() {
		return vanadium$frameWait;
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
		long t0 = VANADIUM$DIAG_GL ? System.nanoTime() : 0L;
		vanadium$retiringFrame = true;
		try {
			if (!awaitSubmit(waitIdx, Long.MAX_VALUE)) {
				throw new IllegalStateException("Failed to wait for frame completion");
			}
		} finally {
			vanadium$retiringFrame = false;
		}
		transientMemory.rotate();
		if (VANADIUM$DIAG_GL) {
			vanadium$recordGlDiagSample(System.nanoTime() - t0, waitIdx);
		}
	}

	@Unique
	private void vanadium$flushDeferredFboUnbind() {
		if (vanadium$deferredFboUnbind) {
			vanadium$deferredFboUnbind = false;
			GlStateManager._glBindFramebuffer(36160, 0);
		}
	}

	@Unique
	private static boolean vanadium$canDeferFullClear(GpuTexture texture) {
		return VANADIUM$COALESCE_CLEARS
			&& DispatchSettings.glDispatch()
			&& texture != null
			&& !texture.isClosed()
			&& texture.getMipLevels() == 1
			&& texture.getDepthOrLayers() == 1;
	}

	@Unique
	private static boolean vanadium$isFullTextureArea(GpuTextureView view, RenderPass.RenderArea area) {
		if (view == null || area == null || view.baseMipLevel() != 0 || view.mipLevels() != 1) {
			return false;
		}
		GpuTexture tex = view.texture();
		return area.x() == 0 && area.y() == 0
			&& area.width() == tex.getWidth(0) && area.height() == tex.getHeight(0);
	}

	@Unique
	private void vanadium$flushPendingClears() {
		GpuTexture colorTex = vanadium$pendingClearColorTex;
		GpuTexture depthTex = vanadium$pendingClearDepthTex;
		if (colorTex == null && depthTex == null) {
			return;
		}
		vanadium$pendingClearColorTex = null;
		vanadium$pendingClearDepthTex = null;
		vanadium$deferredFboUnbind = false;
		vanadium$cleanPass = null;
		vanadium$cleanPipeline = null;
		vanadium$drawBuffersPass = null;
		vanadium$flushingClears = true;
		try {
			boolean cLive = colorTex != null && !colorTex.isClosed();
			boolean dLive = depthTex != null && !depthTex.isClosed();
			if (cLive && dLive
				&& colorTex.getWidth(0) == depthTex.getWidth(0)
				&& colorTex.getHeight(0) == depthTex.getHeight(0)) {
				clearColorAndDepthTextures(colorTex,
					new org.joml.Vector4f(vanadium$pendingClearR, vanadium$pendingClearG, vanadium$pendingClearB, vanadium$pendingClearA),
					depthTex, vanadium$pendingClearDepth);
			} else {
				if (cLive) {
					clearColorTexture(colorTex,
						new org.joml.Vector4f(vanadium$pendingClearR, vanadium$pendingClearG, vanadium$pendingClearB, vanadium$pendingClearA));
				}
				if (dLive) {
					clearDepthTexture(depthTex, vanadium$pendingClearDepth);
				}
			}
		} finally {
			vanadium$flushingClears = false;
		}
	}

	@WrapMethod(method = "clearColorTexture")
	private void vanadium$deferFullColorClear(GpuTexture texture, Vector4fc color, Operation<Void> original) {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
		if (!vanadium$flushingClears && !vanadium$passOpen && color != null && vanadium$canDeferFullClear(texture)) {
			if (vanadium$pendingClearColorTex != null && vanadium$pendingClearColorTex != texture) {
				vanadium$flushPendingClears();
			}
			vanadium$pendingClearColorTex = texture;
			vanadium$pendingClearR = color.x();
			vanadium$pendingClearG = color.y();
			vanadium$pendingClearB = color.z();
			vanadium$pendingClearA = color.w();
			return;
		}
		if (!vanadium$flushingClears) {
			vanadium$flushPendingClears();
		}
		vanadium$deferredFboUnbind = false;
		vanadium$cleanPass = null;
		vanadium$cleanPipeline = null;
		original.call(texture, color);
	}

	@WrapMethod(method = "clearDepthTexture")
	private void vanadium$deferFullDepthClear(GpuTexture texture, double depth, Operation<Void> original) {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
		vanadium$drawBuffersPass = null;
		if (!vanadium$flushingClears && !vanadium$passOpen && vanadium$canDeferFullClear(texture)) {
			if (vanadium$pendingClearDepthTex != null && vanadium$pendingClearDepthTex != texture) {
				vanadium$flushPendingClears();
			}
			vanadium$pendingClearDepthTex = texture;
			vanadium$pendingClearDepth = depth;
			return;
		}
		if (!vanadium$flushingClears) {
			vanadium$flushPendingClears();
		}
		vanadium$deferredFboUnbind = false;
		vanadium$cleanPass = null;
		vanadium$cleanPipeline = null;
		original.call(texture, depth);
	}

	@WrapMethod(method = "clearColorAndDepthTextures(Lcom/mojang/blaze3d/textures/GpuTexture;Lorg/joml/Vector4fc;Lcom/mojang/blaze3d/textures/GpuTexture;D)V")
	private void vanadium$deferFullColorAndDepthClear(GpuTexture colorTex, Vector4fc color, GpuTexture depthTex, double depth,
													  Operation<Void> original) {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
		if (!vanadium$flushingClears && !vanadium$passOpen && color != null
			&& vanadium$canDeferFullClear(colorTex) && vanadium$canDeferFullClear(depthTex)) {
			if ((vanadium$pendingClearColorTex != null && vanadium$pendingClearColorTex != colorTex)
				|| (vanadium$pendingClearDepthTex != null && vanadium$pendingClearDepthTex != depthTex)) {
				vanadium$flushPendingClears();
			}
			vanadium$pendingClearColorTex = colorTex;
			vanadium$pendingClearR = color.x();
			vanadium$pendingClearG = color.y();
			vanadium$pendingClearB = color.z();
			vanadium$pendingClearA = color.w();
			vanadium$pendingClearDepthTex = depthTex;
			vanadium$pendingClearDepth = depth;
			return;
		}
		if (!vanadium$flushingClears) {
			vanadium$flushPendingClears();
		}
		vanadium$deferredFboUnbind = false;
		vanadium$cleanPass = null;
		vanadium$cleanPipeline = null;
		original.call(colorTex, color, depthTex, depth);
	}

	@Inject(method = "submit", at = @At("HEAD"))
	private void vanadium$checkDispatchAtSubmit(CallbackInfo ci) {
		// Retire any prior deferred frame before starting another submit while preserving a fresh arm.
		vanadium$finishPendingRetirement();
		vanadium$flushPendingClears();
		vanadium$flushDeferredFboUnbind();
		if (VANADIUM$DIAG_GL) {
			vanadium$glSubmitStartNs = System.nanoTime();
			if (vanadium$glTsStartWritten && vanadium$glTsQueries != null) {
				int slot = (int) (currentSubmitIndex & 3L);
				GL33C.glQueryCounter(vanadium$glTsQueries[slot * 2 + 1], GL33C.GL_TIMESTAMP);
				vanadium$glTsEnd[slot] = true;
				vanadium$glTsStartWritten = false;
			}
		}
		Arrays.fill(vanadium$zeroPollChecked, -1L);
		vanadium$drawBuffersPass = null;
		vanadium$setupPass = null;
		vanadium$cleanPass = null;
		vanadium$cleanPipeline = null;
		// Reset per-frame so any raw GL calls made by third-party mods between frames never linger.
		GlStateCache.invalidateAll();
		vanadium$observeDispatch(DispatchSettings.refreshGlDispatch());
	}

	@WrapOperation(
		method = "submit",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/opengl/GlCommandEncoder;awaitSubmit(JJ)Z")
	)
	private boolean vanadium$deferMandatoryWaitInSubmit(GlCommandEncoder self, long submitIndex, long timeoutNs,
														Operation<Boolean> original) {
		if (vanadium$deferRetirementArmed && timeoutNs == Long.MAX_VALUE) {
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
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/opengl/GlTransientMemory;rotate()V")
	)
	private void vanadium$deferRotateWithWait(GlTransientMemory memory, Operation<Void> original) {
		if (vanadium$hasDeferredRetirement) {
			return;
		}
		original.call(memory);
	}

	@Inject(method = "transientMemory", at = @At("HEAD"))
	private void vanadium$drainBeforeTransientMemory(CallbackInfoReturnable<?> cir) {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
	}

	@Inject(
		method = {
			"writeToBuffer", "copyToBuffer"
		},
		at = @At("HEAD")
	)
	private void vanadium$drainBeforeBufferUse(CallbackInfo ci) {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
	}

	@Override
	public void vanadium$flushBeforeExternalPresent() {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
		vanadium$flushPendingClears();
		vanadium$flushDeferredFboUnbind();
		vanadium$cleanPass = null;
		vanadium$cleanPipeline = null;
	}

	@Inject(
		method = {
			"writeToTexture", "copyBufferToTexture", "copyTextureToBuffer", "copyTextureToTexture",
			"clearColorAndDepthTextures(Lcom/mojang/blaze3d/textures/GpuTexture;Lorg/joml/Vector4fc;Lcom/mojang/blaze3d/textures/GpuTexture;DIIII)V",
			"presentTexture", "writeTimestamp"
		},
		at = @At("HEAD")
	)
	private void vanadium$drainAndFlushBeforeTextureOrPresentUse(CallbackInfo ci) {
		vanadium$flushBeforeExternalPresent();
	}

	@Inject(method = "submit", at = @At("RETURN"))
	private void vanadium$diagGlSubmitReturn(CallbackInfo ci) {
		if (!VANADIUM$DIAG_GL || vanadium$hasDeferredRetirement) return;
		vanadium$recordGlDiagSample(System.nanoTime() - vanadium$glSubmitStartNs, currentSubmitIndex - fences.length);
	}

	@Override
	public void vanadium$recordDiagSwap(long swapNs) {
		if (VANADIUM$DIAG_GL) {
			vanadium$glDiagSwapNs += swapNs;
		}
	}

	@Unique
	private void vanadium$recordGlDiagSample(long waitNs, long retired) {
		long now = System.nanoTime();
		vanadium$glDiagWaitNs += waitNs;
		vanadium$glDiagFrames++;
		if (retired > 0L && vanadium$glTsQueries != null) {
			int slot = (int) (retired & 3L);
			if (vanadium$glTsEnd[slot] && vanadium$glTsSubmit[slot] == retired) {
				vanadium$glTsEnd[slot] = false;
				int avail = org.lwjgl.opengl.GL15C.glGetQueryObjecti(vanadium$glTsQueries[slot * 2 + 1], org.lwjgl.opengl.GL15C.GL_QUERY_RESULT_AVAILABLE);
				if (avail != 0) {
					long t0 = GL33C.glGetQueryObjecti64(vanadium$glTsQueries[slot * 2], org.lwjgl.opengl.GL15C.GL_QUERY_RESULT);
					long t1 = GL33C.glGetQueryObjecti64(vanadium$glTsQueries[slot * 2 + 1], org.lwjgl.opengl.GL15C.GL_QUERY_RESULT);
					if (t1 > t0) {
						long idle = 0L;
						long start = t0;
						if (vanadium$glLastRetired == retired - 1L) {
							if (t0 > vanadium$glLastEndNs) idle = t0 - vanadium$glLastEndNs;
							else if (vanadium$glLastEndNs > t0) start = vanadium$glLastEndNs;
						}
						vanadium$glLastEndNs = t1;
						vanadium$glLastRetired = retired;
						if (t1 > start) {
							vanadium$glDiagGpuNs += (t1 - start);
							vanadium$glDiagIdleNs += idle;
							if (idle > 15_000L) vanadium$glDiagIdleHits++;
							vanadium$glDiagSamples++;
						}
					}
				}
			}
		}
		if (vanadium$glDiagLastReportNs == 0L) {
			vanadium$glDiagLastReportNs = now;
		} else if (now - vanadium$glDiagLastReportNs >= 2_000_000_000L && vanadium$glDiagFrames > 0L) {
			long elapsed = now - vanadium$glDiagLastReportNs;
			long s = Math.max(1L, vanadium$glDiagSamples);
			double frameUs = (elapsed / 1000.0) / vanadium$glDiagFrames;
			double swapUs = vanadium$glDiagSwapNs / (vanadium$glDiagFrames * 1000.0);
			double waitUs = vanadium$glDiagWaitNs / (vanadium$glDiagFrames * 1000.0);
			double renderUs = Math.max(0.0, frameUs - swapUs - waitUs);
			org.slf4j.LoggerFactory.getLogger("Vanadium/GlDiag").info(
				"GlDiag: fps={} frame={}us | render={}us swap={}us submitWait={}us | gpu={}us idle={}us ({}% >15us, n={})",
				String.format("%.1f", vanadium$glDiagFrames * 1e9 / elapsed),
				String.format("%.0f", frameUs),
				String.format("%.0f", renderUs),
				String.format("%.0f", swapUs),
				String.format("%.0f", waitUs),
				String.format("%.0f", vanadium$glDiagGpuNs / (s * 1000.0)),
				String.format("%.1f", vanadium$glDiagIdleNs / (s * 1000.0)),
				String.format("%.1f", 100.0 * vanadium$glDiagIdleHits / s),
				vanadium$glDiagSamples
			);
			vanadium$glDiagFrames = 0L;
			vanadium$glDiagWaitNs = 0L;
			vanadium$glDiagSwapNs = 0L;
			vanadium$glDiagGpuNs = 0L;
			vanadium$glDiagIdleNs = 0L;
			vanadium$glDiagIdleHits = 0L;
			vanadium$glDiagSamples = 0L;
			vanadium$glDiagLastReportNs = now;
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

	@WrapMethod(method = "trySetup")
	private boolean vanadium$fastCleanSetup(@Coerce Object pass, Collection<String> dynamicUniforms, Operation<Boolean> original) {
		if (VANADIUM$CLEAN_SETUP
			&& !GlRenderPass.VALIDATION
			&& !SharedConstants.IS_RUNNING_IN_IDE
			&& pass == vanadium$cleanPass
			&& DispatchSettings.glDispatch()
			&& vanadium$cleanRevision == GlStateCache.stateRevision()
			&& vanadium$cleanBatchUboEpoch == vanadium$batchUboEpoch
			&& vanadium$cleanFramebuffer == GlStateManager.getFrameBuffer(GL_DRAW_FRAMEBUFFER)
			&& pass instanceof GlStateCache.RenderPassState state
			&& state.vanadium$isCleanForSetup(vanadium$cleanPipeline)) {
			return true;
		}
		boolean ok = original.call(pass, dynamicUniforms);
		if (ok && vanadium$setupDispatch && !GlRenderPass.VALIDATION && !SharedConstants.IS_RUNNING_IN_IDE
			&& pass instanceof GlStateCache.RenderPassState state) {
			state.vanadium$markScissorClean();
			vanadium$cleanPass = pass;
			vanadium$cleanPipeline = state.vanadium$currentPipeline();
			vanadium$cleanRevision = GlStateCache.stateRevision();
			vanadium$cleanFramebuffer = GlStateManager.getFrameBuffer(GL_DRAW_FRAMEBUFFER);
			vanadium$cleanBatchUboEpoch = vanadium$batchUboEpoch;
		} else {
			vanadium$cleanPass = null;
			vanadium$cleanPipeline = null;
		}
		return ok;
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
	private void vanadium$invalidateCacheAtPass(RenderPassDescriptor descriptor, CallbackInfoReturnable<?> cir) {
		if (vanadium$hasDeferredRetirement) {
			vanadium$drainDeferredRetirement();
		}
		if (VANADIUM$DIAG_GL && !vanadium$glTsStartWritten && vanadium$glTsQueries != null) {
			int slot = (int) (currentSubmitIndex & 3L);
			GL33C.glQueryCounter(vanadium$glTsQueries[slot * 2], GL33C.GL_TIMESTAMP);
			vanadium$glTsSubmit[slot] = currentSubmitIndex;
			vanadium$glTsEnd[slot] = false;
			vanadium$glTsStartWritten = true;
		}
		vanadium$foldClearColor = false;
		vanadium$foldClearDepth = false;
		if (vanadium$pendingClearColorTex != null || vanadium$pendingClearDepthTex != null) {
			List<RenderPassDescriptor.Attachment<java.util.Optional<Vector4fc>>> colors = descriptor.colorAttachments();
			boolean singleColor = colors != null && colors.size() == 1
				&& colors.get(0) != null && colors.get(0).textureView() != null;
			GpuTextureView cView = singleColor ? colors.get(0).textureView() : null;
			boolean cHasClear = singleColor && colors.get(0).clearValue().isPresent();
			RenderPassDescriptor.Attachment<java.util.OptionalDouble> dAtt = descriptor.depthAttachment();
			GpuTextureView dView = dAtt != null ? dAtt.textureView() : null;
			boolean dHasClear = dAtt != null && dAtt.clearValue().isPresent();
			RenderPass.RenderArea area = RenderPlatform.renderArea(descriptor);

			if (vanadium$pendingClearColorTex != null && singleColor
				&& cView.texture() == vanadium$pendingClearColorTex
				&& vanadium$isFullTextureArea(cView, area)) {
				vanadium$pendingClearColorTex = null;
				if (!cHasClear) {
					vanadium$foldClearColor = true;
					vanadium$foldClearR = vanadium$pendingClearR;
					vanadium$foldClearG = vanadium$pendingClearG;
					vanadium$foldClearB = vanadium$pendingClearB;
					vanadium$foldClearA = vanadium$pendingClearA;
				}
			}
			if (vanadium$pendingClearDepthTex != null && dView != null
				&& dView.texture() == vanadium$pendingClearDepthTex
				&& vanadium$isFullTextureArea(dView, area)) {
				vanadium$pendingClearDepthTex = null;
				if (!dHasClear) {
					vanadium$foldClearDepth = true;
					vanadium$foldClearDepthVal = vanadium$pendingClearDepth;
				}
			}
			if (vanadium$pendingClearColorTex != null || vanadium$pendingClearDepthTex != null) {
				vanadium$flushPendingClears();
			}
		}
		boolean dispatch = DispatchSettings.refreshGlDispatch();
		boolean continuous = vanadium$deferredFboUnbind && VANADIUM$PASS_CONTINUITY && dispatch
			&& !vanadium$passOpen && !VisualsRuntime.externalShadersActive()
			&& GlStateManager.getFrameBuffer(GL_DRAW_FRAMEBUFFER) == vanadium$deferredFboId;
		vanadium$deferredFboUnbind = false;
		vanadium$hadOpenPass = vanadium$passOpen;
		vanadium$passOpen = true;
		vanadium$cleanPass = null;
		vanadium$cleanPipeline = null;
		if (!continuous) {
			GlStateCache.invalidateAll();
		}
		vanadium$observeDispatch(dispatch);
	}

	@Inject(method = "createRenderPass", at = @At("RETURN"))
	private void vanadium$applyFoldedClearsAfterPassBind(RenderPassDescriptor descriptor, CallbackInfoReturnable<?> cir) {
		if (!vanadium$foldClearColor && !vanadium$foldClearDepth) {
			return;
		}
		boolean doColor = vanadium$foldClearColor;
		boolean doDepth = vanadium$foldClearDepth;
		vanadium$foldClearColor = false;
		vanadium$foldClearDepth = false;
		int mask = 0;
		GlStateManager._disableScissorTest();
		if (doColor) {
			GL33C.glClearColor(vanadium$foldClearR, vanadium$foldClearG, vanadium$foldClearB, vanadium$foldClearA);
			GlStateManager._colorMask(15);
			mask |= GL11C.GL_COLOR_BUFFER_BIT;
		}
		if (doDepth) {
			GL33C.glClearDepth(vanadium$foldClearDepthVal);
			GlStateManager._depthMask(true);
			mask |= GL11C.GL_DEPTH_BUFFER_BIT;
		}
		if (mask != 0) {
			GlStateManager._clear(mask);
			this.lastPipeline = null;
		}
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
		long waitStart = timeoutNs != 0L && FrameStallDiagnostics.isEnabled() ? System.nanoTime() : 0L;
		boolean probe = timeoutNs == Long.MAX_VALUE && vanadium$frameWait != null
			&& GlFrameWait.eligible(currentSubmitIndex, submitIndex, timeoutNs, VanadiumPacerRuntime.allowGlFrameProbe());
		boolean dxgiProbe = probe && vanadium$retiringFrame && GlDxgiAsyncPresenter.ownsCurrentFrame();
		int status;
		if (dxgiProbe) status = vanadium$frameWait.awaitDxgi(fence, waitStart);
		else if (probe) status = vanadium$frameWait.await(fence);
		else status = GlStateManager._glClientWaitSync(fence, GL_SYNC_FLUSH_COMMANDS_BIT, timeoutNs);
		if (waitStart != 0L) {
			long elapsed = System.nanoTime() - waitStart;
			FrameStallDiagnostics.addFenceWaitNs(elapsed);
			if (elapsed >= 2_000_000L) {
				FrameStallDiagnostics.recordGlWait(elapsed, currentSubmitIndex - submitIndex,
					vanadium$retiringFrame, GlDxgiAsyncPresenter.ownsCurrentFrame(),
					dxgiProbe ? vanadium$frameWait.probeBeforeBlockNs() : -1L);
			}
		}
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
				vanadium$flushPendingClears();
				vanadium$flushDeferredFboUnbind();
			}
			vanadium$drawBuffersPass = null;
			vanadium$cleanPass = null;
			vanadium$cleanPipeline = null;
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
		if (!programChanged
			&& vanadium$setupPass == vanadium$cleanPass
			&& vanadium$cleanRevision == GlStateCache.stateRevision()
			&& vanadium$cleanBatchUboEpoch == vanadium$batchUboEpoch
			&& vanadium$setupPass instanceof GlStateCache.RenderPassState state
			&& !state.vanadium$hasAnyDirtyUniforms()) {
			return Set.of();
		}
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
		vanadium$batchUboEpoch++;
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
		vanadium$cleanPass = null;
		vanadium$cleanPipeline = null;
		vanadium$passOpen = false;
	}

	@WrapOperation(
		method = "submitRenderPass",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/opengl/GlStateManager;_glBindFramebuffer(II)V")
	)
	private void vanadium$deferFramebufferUnbind(int target, int framebuffer, Operation<Void> original) {
		if (framebuffer == 0 && target == 36160 && VANADIUM$PASS_CONTINUITY
			&& DispatchSettings.glDispatch() && !vanadium$hadOpenPass && !VisualsRuntime.externalShadersActive()) {
			int bound = GlStateManager.getFrameBuffer(GL_DRAW_FRAMEBUFFER);
			if (bound != 0) {
				vanadium$deferredFboUnbind = true;
				vanadium$deferredFboId = bound;
				return;
			}
		}
		vanadium$deferredFboUnbind = false;
		original.call(target, framebuffer);
	}
}
