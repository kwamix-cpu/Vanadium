package com.gauntlet.mixin.client.backend;

import com.gauntlet.core.render.SmallNameSet;
import com.gauntlet.render.backend.DispatchSettings;
import com.gauntlet.render.backend.GlRenderPassBridge;
import com.gauntlet.render.backend.GlRenderPassPool;
import com.gauntlet.render.backend.GlStateCache;
import com.gauntlet.render.backend.RenderPassTextureBinding;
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

@Mixin(targets = "com.mojang.blaze3d.opengl.GlRenderPass")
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

	@Unique private static final HashMap<String, GpuBufferSlice> GAUNTLET_DETACHED_UNIFORMS = new HashMap<>(0);
	@Unique private static final HashMap<String, Object> GAUNTLET_DETACHED_SAMPLERS = new HashMap<>(0);
	@Unique private static final Set<String> GAUNTLET_DETACHED_DIRTY = Set.of();
	@Unique private static final GpuBufferSlice[] GAUNTLET_DETACHED_VERTEX_BUFFERS = new GpuBufferSlice[16];
	// Only closed passes can reach it, so stray post-close scissor writes never touch a live pass.
	@Unique private static final ScissorState GAUNTLET_DETACHED_SCISSOR = new ScissorState();

	@Unique private SmallNameSet gauntlet$dirtyDynamicUniforms;
	@Unique private long gauntlet$registeredMask;
	@Unique private ArrayList<String> gauntlet$otherNames;
	@Unique private boolean gauntlet$pooledUniforms;
	@Unique private boolean gauntlet$pooledSamplers;
	@Unique private boolean gauntlet$pooledDirty;
	@Unique private boolean gauntlet$pooledDynamicDirty;
	@Unique private boolean gauntlet$pooledVertexBuffers;
	@Unique private boolean gauntlet$poolVertexBuffers;
	@Unique private boolean gauntlet$pooledScissor;
	@Unique private boolean gauntlet$detached;

	@Unique
	private boolean gauntlet$canPool() {
		return RenderSystem.isOnRenderThread()
			&& !VALIDATION
			&& DispatchSettings.glDispatch()
			&& "com.mojang.blaze3d.opengl.GlRenderPass".equals(this.getClass().getName());
	}

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/HashMap;", ordinal = 0))
	private HashMap<String, GpuBufferSlice> gauntlet$acquireUniformMap() {
		if (gauntlet$canPool()) {
			gauntlet$pooledUniforms = true;
			return GlRenderPassPool.acquireUniformMap();
		}
		return new HashMap<>();
	}

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/HashMap;", ordinal = 1))
	private HashMap<String, Object> gauntlet$acquireSamplerMap() {
		if (gauntlet$canPool()) {
			gauntlet$pooledSamplers = true;
			return GlRenderPassPool.acquireSamplerMap();
		}
		return new HashMap<>();
	}

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Lcom/mojang/blaze3d/systems/ScissorState;"))
	private ScissorState gauntlet$acquireScissorState() {
		// The constructor immediately overwrites every field via setFrom(defaultScissorState).
		if (gauntlet$canPool()) {
			gauntlet$pooledScissor = true;
			return GlRenderPassPool.acquireScissorState();
		}
		return new ScissorState();
	}

	@Unique private static final HashSet<String> GAUNTLET_SENTINEL_HASH_SET = new HashSet<>(0);

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/HashSet;"))
	private HashSet<String> gauntlet$placeholderDirtySet() {
		// Field type is Set<String>, while bytecode NEW constructs HashSet; return a shared
		// never-mutated sentinel here and install the pooled SmallNameSet on PUTFIELD below.
		return GAUNTLET_SENTINEL_HASH_SET;
	}

	@Redirect(
		method = "<init>",
		at = @At(value = "FIELD", target = "Lcom/mojang/blaze3d/opengl/GlRenderPass;dirtyUniforms:Ljava/util/Set;", opcode = 181 /* PUTFIELD */)
	)
	private void gauntlet$installDirtySet(@Coerce Object instance, Set<String> ignored) {
		if (gauntlet$canPool()) {
			gauntlet$pooledDirty = true;
			this.dirtyUniforms = GlRenderPassPool.acquireDirtySet();
		} else {
			this.dirtyUniforms = new HashSet<>();
		}
	}

	@ModifyConstant(method = "<init>", constant = @Constant(intValue = 16))
	private int gauntlet$shrinkVertexArray(int length) {
		gauntlet$poolVertexBuffers = gauntlet$canPool();
		return gauntlet$poolVertexBuffers ? 0 : length;
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void gauntlet$installVertexBuffers(CallbackInfo ci) {
		if (gauntlet$poolVertexBuffers) {
			gauntlet$pooledVertexBuffers = true;
			this.vertexBuffers = GlRenderPassPool.acquireVertexBuffers(16);
		}
	}

	@Unique
	private void gauntlet$ensureAttached() {
		if (!gauntlet$detached) {
			return;
		}
		gauntlet$detached = false;
		if (uniforms == GAUNTLET_DETACHED_UNIFORMS) {
			uniforms = new HashMap<>();
		}
		if (samplers == GAUNTLET_DETACHED_SAMPLERS) {
			samplers = new HashMap<>();
		}
		if (dirtyUniforms == GAUNTLET_DETACHED_DIRTY) {
			dirtyUniforms = new HashSet<>();
		}
		if (vertexBuffers == GAUNTLET_DETACHED_VERTEX_BUFFERS) {
			vertexBuffers = new GpuBufferSlice[16];
		}
		if (scissorState == GAUNTLET_DETACHED_SCISSOR) {
			ScissorState reattached = new ScissorState();
			reattached.setFrom(defaultScissorState);
			scissorState = reattached;
		}
	}

	@Override
	public boolean gauntlet$tryParkForReuse() {
		if (!RenderSystem.isOnRenderThread()
			|| VALIDATION
			|| !DispatchSettings.glDispatch()
			|| gauntlet$detached
			|| ((Object) this).getClass() != GlRenderPass.class
			|| !((Object) this.encoder instanceof GlRenderPassBridge.EncoderPool pool)) {
			return false;
		}
		if (!pool.gauntlet$parkRenderPass((GlRenderPass) (Object) this)) {
			return false;
		}
		this.pipeline = null;
		this.vertexBufferDirty = true;
		this.indexBuffer = null;
		this.indexType = IndexType.INT;
		this.uniforms.clear();
		this.samplers.clear();
		this.dirtyUniforms.clear();
		gauntlet$clearRegistered();
		Arrays.fill(this.vertexBuffers, null);
		this.scissorState.disable();
		this.defaultScissorState = GAUNTLET_DETACHED_SCISSOR;
		if (this.gauntlet$dirtyDynamicUniforms != null) {
			this.gauntlet$dirtyDynamicUniforms.clear();
		}
		return true;
	}

	@Override
	public boolean gauntlet$tryReinit(
		GlCommandEncoder enc,
		GlDevice dev,
		boolean depth,
		int colorCount,
		ScissorState defaultScissor
	) {
		if (enc != this.encoder || dev != this.device || VALIDATION || gauntlet$detached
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
		return true;
	}

	@Override
	public void gauntlet$releasePassStorage() {
		if (!RenderSystem.isOnRenderThread()) {
			return;
		}
		if (gauntlet$pooledUniforms) {
			gauntlet$pooledUniforms = false;
			HashMap<String, GpuBufferSlice> released = uniforms;
			uniforms = GAUNTLET_DETACHED_UNIFORMS;
			gauntlet$detached = true;
			GlRenderPassPool.releaseUniformMap(released);
		}
		if (gauntlet$pooledSamplers) {
			gauntlet$pooledSamplers = false;
			HashMap<String, Object> released = samplers;
			samplers = GAUNTLET_DETACHED_SAMPLERS;
			gauntlet$detached = true;
			GlRenderPassPool.releaseSamplerMap(released);
		}
		gauntlet$clearRegistered();
		if (gauntlet$pooledDirty) {
			gauntlet$pooledDirty = false;
			Set<String> released = dirtyUniforms;
			dirtyUniforms = GAUNTLET_DETACHED_DIRTY;
			gauntlet$detached = true;
			if (released instanceof SmallNameSet set) {
				GlRenderPassPool.releaseDirtySet(set);
			}
		}
		if (gauntlet$pooledVertexBuffers) {
			gauntlet$pooledVertexBuffers = false;
			GpuBufferSlice[] released = vertexBuffers;
			vertexBuffers = GAUNTLET_DETACHED_VERTEX_BUFFERS;
			gauntlet$detached = true;
			GlRenderPassPool.releaseVertexBuffers(released);
		}
		if (gauntlet$pooledScissor) {
			gauntlet$pooledScissor = false;
			ScissorState released = scissorState;
			scissorState = GAUNTLET_DETACHED_SCISSOR;
			gauntlet$detached = true;
			GlRenderPassPool.releaseScissorState(released);
		}
		if (gauntlet$dirtyDynamicUniforms != null) {
			SmallNameSet released = gauntlet$dirtyDynamicUniforms;
			gauntlet$dirtyDynamicUniforms = null;
			if (gauntlet$pooledDynamicDirty) {
				gauntlet$pooledDynamicDirty = false;
				GlRenderPassPool.releaseDirtySet(released);
			}
		}
	}

	@Override
	public boolean gauntlet$hasDirtyUniforms(long uniformBufferMask) {
		return dirtyUniforms instanceof SmallNameSet dirty
			? dirty.mayIntersect(uniformBufferMask) : !dirtyUniforms.isEmpty();
	}

	@Override
	public int gauntlet$colorAttachmentCount() {
		return colorAttachmentCount;
	}

	@Override
	public void gauntlet$applyScissor() {
		if (isScissorEnabled()) {
			GlStateManager._enableScissorTest();
			GlStateManager._scissorBox(getScissorX(), getScissorY(), getScissorWidth(), getScissorHeight());
		} else {
			GlStateManager._disableScissorTest();
		}
	}

	@Redirect(
		method = "setPipeline",
		at = @At(value = "INVOKE", target = "Ljava/util/HashMap;keySet()Ljava/util/Set;")
	)
	private Set<String> gauntlet$pipelineBindings(HashMap<String, ?> map) {
		if (dirtyUniforms instanceof SmallNameSet dirty && DispatchSettings.glDispatch()) {
			// Vanilla visits uniforms then samplers. The registration set covers their union.
			if (map == uniforms) {
				dirty.addMask(gauntlet$registeredMask);
				if (gauntlet$otherNames != null) GlRenderPassPool.replayOtherNames(dirty, gauntlet$otherNames);
			}
			return Set.of();
		}
		return map.keySet();
	}

	@Unique
	private void gauntlet$clearRegistered() {
		gauntlet$registeredMask = 0;
		if (gauntlet$otherNames != null) gauntlet$otherNames.clear();
	}

	@Unique
	private void gauntlet$bindingChanged(String name, boolean bound) {
		if (!(dirtyUniforms instanceof SmallNameSet dirty)) {
			dirtyUniforms.add(name);
			return;
		}
		long bit = SmallNameSet.bit(name);
		if (bit != 0) {
			dirty.addMask(bit);
			if (bound) gauntlet$registeredMask |= bit;
			else gauntlet$registeredMask &= ~bit;
		} else {
			dirty.add(name);
			if (bound) {
				if (gauntlet$otherNames == null) gauntlet$otherNames = new ArrayList<>(4);
				if (!gauntlet$otherNames.contains(name)) gauntlet$otherNames.add(name);
			} else if (gauntlet$otherNames != null) {
				gauntlet$otherNames.remove(name);
			}
		}
	}

	@Redirect(
		method = "setPipeline",
		at = @At(value = "INVOKE", target = "Ljava/util/Set;addAll(Ljava/util/Collection;)Z")
	)
	private boolean gauntlet$skipEmptyAddAll(Set<String> target, Collection<String> keys) {
		return !keys.isEmpty() && target.addAll(keys);
	}

	/**
	 * @author Gauntlet
	 * @reason Eliminates {@code CallbackInfo} allocations on every texture bind while skipping
	 *         unchanged view+sampler pairs when GL dispatch caching is active.
	 */
	@Overwrite
	public void bindTexture(String name, GpuTextureView view, GpuSampler sampler) {
		gauntlet$ensureAttached();
		if (sampler == null) {
			samplers.remove(name);
			gauntlet$bindingChanged(name, uniforms.containsKey(name));
			return;
		}
		if (!VALIDATION && DispatchSettings.glDispatch()
				&& samplers.get(name) instanceof RenderPassTextureBinding.OpenGl previous
				&& previous.gauntlet$view() == view && previous.gauntlet$sampler() == sampler) {
			return;
		}
		samplers.put(name, GlRenderPassPool.createTextureBinding((GlTextureView) view, (GlSampler) sampler));
		gauntlet$bindingChanged(name, true);
	}

	/**
	 * @author Gauntlet
	 * @reason Eliminates {@code CallbackInfo} and redundant {@code buffer.slice()} allocations when
	 *         comparing whole-buffer uniform bindings.
	 */
	@Overwrite
	public void setUniform(String name, GpuBuffer buffer) {
		gauntlet$ensureAttached();
		if (buffer != null && !gauntlet$consumeDynamicUniform(name) && !VALIDATION && DispatchSettings.glDispatch()
				&& DispatchSettings.sameSlice(uniforms.get(name), buffer, 0L, buffer.size())) {
			return;
		}
		uniforms.put(name, buffer.slice());
		gauntlet$bindingChanged(name, true);
	}

	/**
	 * @author Gauntlet
	 * @reason Eliminates {@code CallbackInfo} allocations on every uniform slice bind.
	 */
	@Overwrite
	public void setUniform(String name, GpuBufferSlice slice) {
		gauntlet$ensureAttached();
		if (!gauntlet$consumeDynamicUniform(name) && !VALIDATION && DispatchSettings.glDispatch()
				&& DispatchSettings.sameSlice(uniforms.get(name), slice)) {
			return;
		}
		uniforms.put(name, slice);
		gauntlet$bindingChanged(name, true);
	}

	@Unique
	private boolean gauntlet$consumeDynamicUniform(String name) {
		return gauntlet$dirtyDynamicUniforms != null && gauntlet$dirtyDynamicUniforms.remove(name);
	}

	@Inject(method = "drawMultipleIndexed", at = @At("RETURN"))
	private <T> void gauntlet$allowUniformRebinds(Collection<RenderPass.Draw<T>> draws, GpuBuffer indexBuffer,
			IndexType indexType, Collection<String> dynamicUniforms, T data, CallbackInfo ci) {
		if (!dynamicUniforms.isEmpty()) {
			if (gauntlet$dirtyDynamicUniforms == null) {
				if (RenderSystem.isOnRenderThread()) {
					gauntlet$pooledDynamicDirty = true;
					gauntlet$dirtyDynamicUniforms = GlRenderPassPool.acquireDirtySet();
				} else {
					gauntlet$dirtyDynamicUniforms = new SmallNameSet(8);
				}
			}
			gauntlet$dirtyDynamicUniforms.addAll(dynamicUniforms);
		}
	}
}
