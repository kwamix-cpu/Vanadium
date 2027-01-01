package com.vanadium.mixin.client.backend;

import com.vanadium.core.render.SmallNameSet;
import com.vanadium.render.backend.DispatchSettings;
import com.vanadium.render.backend.GlRenderPassBridge;
import com.vanadium.render.backend.GlRenderPassPool;
import com.vanadium.render.backend.GlStateCache;
import com.vanadium.render.backend.RenderPassTextureBinding;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.opengl.GlCommandEncoder;
import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.opengl.GlRenderPass;
import com.mojang.blaze3d.opengl.GlRenderPipeline;
import com.mojang.blaze3d.opengl.GlSampler;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTextureView;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.ScissorState;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "com.mojang.blaze3d.opengl.GlRenderPass", priority = 500)
abstract class GlRenderPassMixin implements DispatchSettings.GlUniformState, GlStateCache.RenderPassState, GlRenderPassPool.Releasable, GlRenderPassBridge {
	@Shadow @Final public static boolean VALIDATION;
	@Shadow @Final private GlCommandEncoder encoder;
	@Shadow @Final private GlDevice device;
	@Shadow @Final @Mutable private boolean hasDepthTexture;
	@Shadow protected GlRenderPipeline pipeline;
	@Shadow @Final @Mutable protected HashMap<String, GpuBufferSlice> uniforms;
	@Shadow @Final @Mutable protected HashMap<String, Object> samplers;
	@Shadow @Final @Mutable protected Set<String> dirtyUniforms;
	@Shadow @Final @Mutable protected GpuBufferSlice[] vertexBuffers;
	@Shadow protected boolean vertexBufferDirty;
	@Shadow protected GpuBuffer indexBuffer;
	@Shadow protected IndexType indexType;
	@Shadow @Final @Mutable protected int colorAttachmentCount;
	@Shadow @Final @Mutable private ScissorState scissorState;
	@Shadow @Final @Mutable private ScissorState defaultScissorState;
	@Shadow public abstract boolean isScissorEnabled();
	@Shadow public abstract int getScissorX();
	@Shadow public abstract int getScissorY();
	@Shadow public abstract int getScissorWidth();
	@Shadow public abstract int getScissorHeight();

	@Unique private static final HashMap<String, GpuBufferSlice> VANADIUM_DETACHED_UNIFORMS = new HashMap<>(0);
	@Unique private static final HashMap<String, Object> VANADIUM_DETACHED_SAMPLERS = new HashMap<>(0);
	@Unique private static final Set<String> VANADIUM_DETACHED_DIRTY = Set.of();
	@Unique private static final GpuBufferSlice[] VANADIUM_DETACHED_VERTEX_BUFFERS = new GpuBufferSlice[16];
	// Only closed passes can reach it, so stray post-close scissor writes never touch a live pass.
	@Unique private static final ScissorState VANADIUM_DETACHED_SCISSOR = new ScissorState();
	@Unique private static final HashSet<String> VANADIUM_SENTINEL_HASH_SET = new HashSet<>(0);

	@Unique private SmallNameSet vanadium$dirtyDynamicUniforms;
	@Unique private long vanadium$registeredMask;
	@Unique private ArrayList<String> vanadium$otherNames;
	@Unique private boolean vanadium$pooledUniforms;
	@Unique private boolean vanadium$pooledSamplers;
	@Unique private boolean vanadium$pooledDirty;
	@Unique private boolean vanadium$pooledDynamicDirty;
	@Unique private boolean vanadium$pooledVertexBuffers;
	@Unique private boolean vanadium$poolVertexBuffers;
	@Unique private boolean vanadium$pooledScissor;
	@Unique private boolean vanadium$detached;
	@Unique private boolean vanadium$scissorDirty = true;

	@Unique
	private boolean vanadium$canPool() {
		return RenderSystem.isOnRenderThread()
			&& !VALIDATION
			&& DispatchSettings.glDispatch()
			&& "com.mojang.blaze3d.opengl.GlRenderPass".equals(this.getClass().getName());
	}

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/HashMap;", ordinal = 0))
	private HashMap<String, GpuBufferSlice> vanadium$acquireUniformMap() {
		if (vanadium$canPool()) {
			vanadium$pooledUniforms = true;
			return GlRenderPassPool.acquireUniformMap();
		}
		return new HashMap<>();
	}

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/HashMap;", ordinal = 1))
	private HashMap<String, Object> vanadium$acquireSamplerMap() {
		if (vanadium$canPool()) {
			vanadium$pooledSamplers = true;
			return GlRenderPassPool.acquireSamplerMap();
		}
		return new HashMap<>();
	}

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Lcom/mojang/blaze3d/systems/ScissorState;"))
	private ScissorState vanadium$acquireScissorState() {
		// The constructor immediately overwrites every field via setFrom(defaultScissorState).
		if (vanadium$canPool()) {
			vanadium$pooledScissor = true;
			return GlRenderPassPool.acquireScissorState();
		}
		return new ScissorState();
	}

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/HashSet;"))
	private HashSet<String> vanadium$placeholderDirtySet() {
		// Field type is Set<String>, while bytecode NEW constructs HashSet; return a shared
		// never-mutated sentinel here and install the pooled SmallNameSet on PUTFIELD below.
		return VANADIUM_SENTINEL_HASH_SET;
	}

	@Redirect(
		method = "<init>",
		at = @At(value = "FIELD", target = "Lcom/mojang/blaze3d/opengl/GlRenderPass;dirtyUniforms:Ljava/util/Set;", opcode = 181 /* PUTFIELD */)
	)
	private void vanadium$installDirtySet(@Coerce Object instance, Set<String> ignored) {
		if (vanadium$canPool()) {
			vanadium$pooledDirty = true;
			this.dirtyUniforms = GlRenderPassPool.acquireDirtySet();
		} else {
			this.dirtyUniforms = new HashSet<>();
		}
	}

	@ModifyConstant(method = "<init>", constant = @Constant(intValue = 16))
	private int vanadium$shrinkVertexArray(int length) {
		vanadium$poolVertexBuffers = vanadium$canPool();
		return vanadium$poolVertexBuffers ? 0 : length;
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$installVertexBuffers(CallbackInfo ci) {
		if (vanadium$poolVertexBuffers) {
			vanadium$pooledVertexBuffers = true;
			this.vertexBuffers = GlRenderPassPool.acquireVertexBuffers(16);
		}
	}

	@Unique
	private void vanadium$ensureAttached() {
		if (!vanadium$detached) {
			return;
		}
		vanadium$detached = false;
		if (uniforms == VANADIUM_DETACHED_UNIFORMS) {
			uniforms = new HashMap<>();
		}
		if (samplers == VANADIUM_DETACHED_SAMPLERS) {
			samplers = new HashMap<>();
		}
		if (dirtyUniforms == VANADIUM_DETACHED_DIRTY) {
			dirtyUniforms = new HashSet<>();
		}
		if (vertexBuffers == VANADIUM_DETACHED_VERTEX_BUFFERS) {
			vertexBuffers = new GpuBufferSlice[16];
		}
		if (scissorState == VANADIUM_DETACHED_SCISSOR) {
			ScissorState reattached = new ScissorState();
			reattached.setFrom(defaultScissorState);
			scissorState = reattached;
		}
	}

	@Override
	public boolean vanadium$tryParkForReuse() {
		if (!RenderSystem.isOnRenderThread()
			|| VALIDATION
			|| !DispatchSettings.glDispatch()
			|| vanadium$detached
			|| ((Object) this).getClass() != GlRenderPass.class
			|| !((Object) this.encoder instanceof GlRenderPassBridge.EncoderPool pool)) {
			return false;
		}
		if (!pool.vanadium$parkRenderPass((GlRenderPass) (Object) this)) {
			return false;
		}
		this.pipeline = null;
		this.vertexBufferDirty = true;
		this.indexBuffer = null;
		this.indexType = IndexType.INT;
		this.uniforms.clear();
		this.samplers.clear();
		this.dirtyUniforms.clear();
		vanadium$clearRegistered();
		Arrays.fill(this.vertexBuffers, null);
		this.scissorState.disable();
		this.defaultScissorState = VANADIUM_DETACHED_SCISSOR;
		if (this.vanadium$dirtyDynamicUniforms != null) {
			this.vanadium$dirtyDynamicUniforms.clear();
		}
		return true;
	}

	@Override
	public boolean vanadium$tryReinit(
		GlCommandEncoder enc,
		GlDevice dev,
		boolean depth,
		int colorCount,
		ScissorState defaultScissor
	) {
		if (enc != this.encoder || dev != this.device || VALIDATION || vanadium$detached
			|| ((Object) this).getClass() != GlRenderPass.class) {
			return false;
		}
		this.hasDepthTexture = depth;
		this.colorAttachmentCount = colorCount;
		this.defaultScissorState = defaultScissor;
		this.scissorState.setFrom(defaultScissor);
		this.pipeline = null;
		this.vertexBufferDirty = true;
		this.indexBuffer = null;
		this.indexType = IndexType.INT;
		this.vanadium$scissorDirty = true;
		return true;
	}

	@Override
	public void vanadium$releasePassStorage() {
		if (!RenderSystem.isOnRenderThread()) {
			return;
		}
		if (vanadium$pooledUniforms) {
			vanadium$pooledUniforms = false;
			HashMap<String, GpuBufferSlice> released = uniforms;
			uniforms = VANADIUM_DETACHED_UNIFORMS;
			vanadium$detached = true;
			GlRenderPassPool.releaseUniformMap(released);
		}
		if (vanadium$pooledSamplers) {
			vanadium$pooledSamplers = false;
			HashMap<String, Object> released = samplers;
			samplers = VANADIUM_DETACHED_SAMPLERS;
			vanadium$detached = true;
			GlRenderPassPool.releaseSamplerMap(released);
		}
		vanadium$clearRegistered();
		if (vanadium$pooledDirty) {
			vanadium$pooledDirty = false;
			Set<String> released = dirtyUniforms;
			dirtyUniforms = VANADIUM_DETACHED_DIRTY;
			vanadium$detached = true;
			if (released instanceof SmallNameSet set) {
				GlRenderPassPool.releaseDirtySet(set);
			}
		}
		if (vanadium$pooledVertexBuffers) {
			vanadium$pooledVertexBuffers = false;
			GpuBufferSlice[] released = vertexBuffers;
			vertexBuffers = VANADIUM_DETACHED_VERTEX_BUFFERS;
			vanadium$detached = true;
			GlRenderPassPool.releaseVertexBuffers(released);
		}
		if (vanadium$pooledScissor) {
			vanadium$pooledScissor = false;
			ScissorState released = scissorState;
			scissorState = VANADIUM_DETACHED_SCISSOR;
			vanadium$detached = true;
			GlRenderPassPool.releaseScissorState(released);
		}
		if (vanadium$dirtyDynamicUniforms != null) {
			SmallNameSet released = vanadium$dirtyDynamicUniforms;
			vanadium$dirtyDynamicUniforms = null;
			if (vanadium$pooledDynamicDirty) {
				vanadium$pooledDynamicDirty = false;
				GlRenderPassPool.releaseDirtySet(released);
			}
		}
	}

	@Override
	public boolean vanadium$hasDirtyUniforms(long uniformBufferMask) {
		return dirtyUniforms instanceof SmallNameSet dirty
			? dirty.mayIntersect(uniformBufferMask) : !dirtyUniforms.isEmpty();
	}

	@Override
	public int vanadium$colorAttachmentCount() {
		return colorAttachmentCount;
	}

	@Override
	public void vanadium$applyScissor() {
		if (isScissorEnabled()) {
			GlStateManager._enableScissorTest();
			GlStateManager._scissorBox(getScissorX(), getScissorY(), getScissorWidth(), getScissorHeight());
		} else {
			GlStateManager._disableScissorTest();
		}
	}

	@Override
	public boolean vanadium$isCleanForSetup(Object expectedPipeline) {
		return expectedPipeline != null
			&& this.pipeline == expectedPipeline
			&& !this.vanadium$scissorDirty
			&& this.dirtyUniforms.isEmpty();
	}

	@Override
	public Object vanadium$currentPipeline() {
		return this.pipeline;
	}

	@Override
	public void vanadium$markScissorClean() {
		this.vanadium$scissorDirty = false;
	}

	@Override
	public boolean vanadium$hasAnyDirtyUniforms() {
		return !this.dirtyUniforms.isEmpty();
	}

	@Inject(method = {"enableScissor", "disableScissor"}, at = @At("HEAD"))
	private void vanadium$markScissorDirty(CallbackInfo ci) {
		this.vanadium$scissorDirty = true;
	}

	@WrapOperation(
		method = "setPipeline",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/opengl/GlDevice;getOrCompilePipeline(Lcom/mojang/blaze3d/pipeline/RenderPipeline;)Lcom/mojang/blaze3d/opengl/GlRenderPipeline;")
	)
	private GlRenderPipeline vanadium$skipSamePipelineLookup(GlDevice dev, com.mojang.blaze3d.pipeline.RenderPipeline requested,
			Operation<GlRenderPipeline> original) {
		GlRenderPipeline current = this.pipeline;
		if (current != null && current.info() == requested && !VALIDATION && DispatchSettings.glDispatch()) {
			return current;
		}
		return original.call(dev, requested);
	}

	@Redirect(
		method = "setPipeline",
		at = @At(value = "INVOKE", target = "Ljava/util/HashMap;keySet()Ljava/util/Set;")
	)
	private Set<String> vanadium$pipelineBindings(HashMap<String, ?> map) {
		if (dirtyUniforms instanceof SmallNameSet dirty && DispatchSettings.glDispatch()) {
			// Vanilla visits uniforms then samplers. The registration set covers their union.
			if (map == uniforms) {
				dirty.addMask(vanadium$registeredMask);
				if (vanadium$otherNames != null) GlRenderPassPool.replayOtherNames(dirty, vanadium$otherNames);
			}
			return Set.of();
		}
		return map.keySet();
	}

	@Unique
	private void vanadium$clearRegistered() {
		vanadium$registeredMask = 0;
		if (vanadium$otherNames != null) vanadium$otherNames.clear();
	}

	@Unique
	private void vanadium$bindingChanged(String name, boolean bound) {
		if (!(dirtyUniforms instanceof SmallNameSet dirty)) {
			dirtyUniforms.add(name);
			return;
		}
		long bit = SmallNameSet.bit(name);
		if (bit != 0) {
			dirty.addMask(bit);
			if (bound) vanadium$registeredMask |= bit;
			else vanadium$registeredMask &= ~bit;
		} else {
			dirty.add(name);
			if (bound) {
				if (vanadium$otherNames == null) vanadium$otherNames = new ArrayList<>(4);
				if (!vanadium$otherNames.contains(name)) vanadium$otherNames.add(name);
			} else if (vanadium$otherNames != null) {
				vanadium$otherNames.remove(name);
			}
		}
	}

	@Redirect(
		method = "setPipeline",
		at = @At(value = "INVOKE", target = "Ljava/util/Set;addAll(Ljava/util/Collection;)Z")
	)
	private boolean vanadium$skipEmptyAddAll(Set<String> target, Collection<String> keys) {
		return !keys.isEmpty() && target.addAll(keys);
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates {@code CallbackInfo} allocations on every texture bind while skipping
	 *         unchanged view+sampler pairs when GL dispatch caching is active.
	 */
	@Overwrite
	public void bindTexture(String name, GpuTextureView view, GpuSampler sampler) {
		vanadium$ensureAttached();
		if (sampler == null) {
			samplers.remove(name);
			vanadium$bindingChanged(name, uniforms.containsKey(name));
			return;
		}
		if (!VALIDATION && DispatchSettings.glDispatch()
				&& samplers.get(name) instanceof RenderPassTextureBinding.OpenGl previous
				&& previous.vanadium$view() == view && previous.vanadium$sampler() == sampler) {
			return;
		}
		samplers.put(name, GlRenderPassPool.createTextureBinding((GlTextureView) view, (GlSampler) sampler));
		vanadium$bindingChanged(name, true);
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates {@code CallbackInfo} and redundant {@code buffer.slice()} allocations when
	 *         comparing whole-buffer uniform bindings.
	 */
	@Overwrite
	public void setUniform(String name, GpuBuffer buffer) {
		vanadium$ensureAttached();
		if (buffer != null && !vanadium$consumeDynamicUniform(name) && !VALIDATION && DispatchSettings.glDispatch()
				&& DispatchSettings.sameSlice(uniforms.get(name), buffer, 0L, buffer.size())) {
			return;
		}
		uniforms.put(name, buffer.slice());
		vanadium$bindingChanged(name, true);
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates {@code CallbackInfo} allocations on every uniform slice bind.
	 */
	@Overwrite
	public void setUniform(String name, GpuBufferSlice slice) {
		vanadium$ensureAttached();
		if (!vanadium$consumeDynamicUniform(name) && !VALIDATION && DispatchSettings.glDispatch()
				&& DispatchSettings.sameSlice(uniforms.get(name), slice)) {
			return;
		}
		uniforms.put(name, slice);
		vanadium$bindingChanged(name, true);
	}

	@Unique
	private boolean vanadium$consumeDynamicUniform(String name) {
		return vanadium$dirtyDynamicUniforms != null && vanadium$dirtyDynamicUniforms.remove(name);
	}

	@Inject(method = "drawMultipleIndexed", at = @At("RETURN"))
	private <T> void vanadium$allowUniformRebinds(Collection<RenderPass.Draw<T>> draws, GpuBuffer indexBuffer,
			IndexType indexType, Collection<String> dynamicUniforms, T data, CallbackInfo ci) {
		if (!dynamicUniforms.isEmpty()) {
			if (vanadium$dirtyDynamicUniforms == null) {
				if (RenderSystem.isOnRenderThread()) {
					vanadium$pooledDynamicDirty = true;
					vanadium$dirtyDynamicUniforms = GlRenderPassPool.acquireDirtySet();
				} else {
					vanadium$dirtyDynamicUniforms = new SmallNameSet(8);
				}
			}
			vanadium$dirtyDynamicUniforms.addAll(dynamicUniforms);
		}
	}
}
