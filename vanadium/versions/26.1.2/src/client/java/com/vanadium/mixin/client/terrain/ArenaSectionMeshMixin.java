package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.ArenaUploads;
import com.vanadium.render.terrain.SectionArena;
import java.util.Arrays;
import java.util.Map;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CompiledSectionMesh.class)
abstract class ArenaSectionMeshMixin implements ArenaUploads.Mesh {
	@Shadow @Final private Map<ChunkSectionLayer, SectionMesh.SectionDraw> draws;
	@Unique private volatile boolean vanadium$closed;
	@Unique private SectionArena.@Nullable Slot vanadium$solid;
	@Unique private SectionArena.@Nullable Slot vanadium$cutout;

	@Unique private final SectionRenderDispatcher.@Nullable RenderSectionBufferSlice[] vanadium$slices =
		new SectionRenderDispatcher.RenderSectionBufferSlice[ChunkSectionLayer.values().length];

	@Override
	public SectionRenderDispatcher.@Nullable RenderSectionBufferSlice vanadium$slice(SectionRenderDispatcher dispatcher, ChunkSectionLayer layer) {
		SectionRenderDispatcher.RenderSectionBufferSlice slice = this.vanadium$slices[layer.ordinal()];
		if (slice == null) {
			slice = this.vanadium$slices[layer.ordinal()] = dispatcher.getRenderSectionSlice((SectionMesh) (Object) this, layer);
		}
		return slice;
	}

	@Override
	public void vanadium$forgetSlices() {
		Arrays.fill(this.vanadium$slices, null);
	}

	@Unique private int vanadium$order;
	@Unique private long vanadium$node;

	@Override
	public int vanadium$order() {
		return this.vanadium$order;
	}

	@Override
	public long vanadium$node() {
		return this.vanadium$node;
	}

	@Override
	public void vanadium$order(int order, long node) {
		this.vanadium$order = order;
		this.vanadium$node = node;
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$free(CallbackInfo ci) {
		this.vanadium$closed = true;
		this.vanadium$release();
	}

	@Override
	public void vanadium$release() {
		if (this.vanadium$solid != null) this.vanadium$solid.free();
		if (this.vanadium$cutout != null) this.vanadium$cutout.free();
		this.vanadium$solid = this.vanadium$cutout = null;
	}

	@Override
	public boolean vanadium$closed() {
		return this.vanadium$closed;
	}

	@Override
	public void vanadium$store(ChunkSectionLayer layer, SectionArena.Slot slot) {
		if (layer == ChunkSectionLayer.SOLID) this.vanadium$solid = slot;
		else this.vanadium$cutout = slot;
	}

	@Override
	public SectionArena.@Nullable Slot vanadium$solid() {
		return this.vanadium$solid;
	}

	@Override
	public SectionArena.@Nullable Slot vanadium$cutout() {
		return this.vanadium$cutout;
	}

	@Override
	public boolean vanadium$hasOwnBuffers() {
		int stored = (this.vanadium$solid == null ? 0 : 1) + (this.vanadium$cutout == null ? 0 : 1);
		return this.draws.size() > stored;
	}
}
