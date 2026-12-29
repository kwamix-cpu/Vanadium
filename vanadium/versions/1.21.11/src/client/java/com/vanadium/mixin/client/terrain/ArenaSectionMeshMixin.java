package com.vanadium.mixin.client.terrain;

import com.vanadium.core.terrain.QuadBuckets;
import com.vanadium.render.terrain.ArenaSectionMesh;
import com.vanadium.render.terrain.ArenaTerrain;
import com.vanadium.render.terrain.FaceGroups;
import com.vanadium.render.terrain.SectionArena;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.Map;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionBuffers;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Uploads the solid and cutout layers of a section into shared memory instead of buffers of their own. */
@Mixin(CompiledSectionMesh.class)
abstract class ArenaSectionMeshMixin implements ArenaSectionMesh {
	@Shadow @Final private Map<ChunkSectionLayer, SectionBuffers> buffers;
	@Unique private SectionArena.@Nullable Slot vanadium$solid;
	@Unique private SectionArena.@Nullable Slot vanadium$cutout;
	/** Until the layer is uploaded. */
	@Unique private @Nullable QuadBuckets vanadium$solidFaces;
	@Unique private @Nullable QuadBuckets vanadium$cutoutFaces;

	/** Runs on the section builder. */
	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$sortFaces(TranslucencyPointOfView view, SectionCompiler.Results results, CallbackInfo ci) {
		this.vanadium$solidFaces = vanadium$sortFaces(results, ChunkSectionLayer.SOLID);
		this.vanadium$cutoutFaces = vanadium$sortFaces(results, ChunkSectionLayer.CUTOUT);
	}

	@Unique
	private static @Nullable QuadBuckets vanadium$sortFaces(SectionCompiler.Results results, ChunkSectionLayer layer) {
		MeshData mesh = results.renderedLayers.get(layer);
		if (mesh == null || mesh.indexBuffer() != null || mesh.drawState().mode() != VertexFormat.Mode.QUADS) return null;
		return FaceGroups.sort(layer, mesh.drawState().format(), mesh.vertexBuffer());
	}

	@Inject(method = "uploadMeshLayer", at = @At("HEAD"), cancellable = true)
	private void vanadium$store(ChunkSectionLayer layer, MeshData mesh, long section, CallbackInfo ci) {
		boolean solid = layer == ChunkSectionLayer.SOLID;
		if (!solid && layer != ChunkSectionLayer.CUTOUT) return;
		// Only the first upload is the mesh whose faces were sorted.
		QuadBuckets faces = solid ? this.vanadium$solidFaces : this.vanadium$cutoutFaces;
		if (solid) this.vanadium$solidFaces = null;
		else this.vanadium$cutoutFaces = null;
		if (this.buffers.containsKey(layer) || !ArenaTerrain.enabled()) return;
		MeshData.DrawState state = mesh.drawState();
		if (mesh.indexBuffer() != null || state.mode() != VertexFormat.Mode.QUADS
				|| state.format() != layer.pipeline().getVertexFormat()) return;
		SectionArena.Slot slot = SectionArena.store(mesh.vertexBuffer(), state.format().getVertexSize(), state.indexCount(),
			SectionPos.x(section), SectionPos.y(section), SectionPos.z(section), faces);
		if (slot == null) return;
		if (solid) {
			if (this.vanadium$solid != null) this.vanadium$solid.free();
			this.vanadium$solid = slot;
		} else {
			if (this.vanadium$cutout != null) this.vanadium$cutout.free();
			this.vanadium$cutout = slot;
		}
		ci.cancel();
	}

	@ModifyReturnValue(method = "hasRenderableLayers", at = @At("RETURN"))
	private boolean vanadium$hasLayers(boolean original) {
		return original || this.vanadium$solid != null || this.vanadium$cutout != null;
	}

	@ModifyReturnValue(method = "isEmpty", at = @At("RETURN"))
	private boolean vanadium$isEmpty(boolean original, ChunkSectionLayer layer) {
		return original && !(layer == ChunkSectionLayer.SOLID && this.vanadium$solid != null
			|| layer == ChunkSectionLayer.CUTOUT && this.vanadium$cutout != null);
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$free(CallbackInfo ci) {
		if (this.vanadium$solid != null) this.vanadium$solid.free();
		if (this.vanadium$cutout != null) this.vanadium$cutout.free();
		this.vanadium$solid = this.vanadium$cutout = null;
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
		return !this.buffers.isEmpty();
	}
}
