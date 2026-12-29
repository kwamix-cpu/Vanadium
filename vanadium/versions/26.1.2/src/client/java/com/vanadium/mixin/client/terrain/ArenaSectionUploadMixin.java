package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.ArenaTerrain;
import com.vanadium.render.terrain.ArenaUploads;
import com.vanadium.render.terrain.SectionArena;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.nio.ByteBuffer;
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
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Sends the solid and cutout layers of a section to shared memory that whole layers draw from at once. */
@Mixin(SectionRenderDispatcher.RenderSection.class)
abstract class ArenaSectionUploadMixin implements ArenaUploads.Target {
	@Shadow private volatile long sectionNode;
	@Shadow @Final SectionRenderDispatcher this$0;
	/** The last thing asked of this section, and the newest one it shows. Meshes from before that are outdated. */
	@Unique private int vanadium$asked;
	@Unique private int vanadium$shown;

	@Shadow
	abstract void vertexBufferUploadCallback(SectionMesh mesh, ChunkSectionLayer layer);

	@Shadow
	protected abstract void releaseSectionMesh(SectionMesh mesh);

	@Inject(method = "addSectionBuffersToUberBuffer", at = @At("HEAD"), cancellable = true)
	private void vanadium$store(ChunkSectionLayer layer, CompiledSectionMesh mesh, @Nullable ByteBuffer vertices, @Nullable ByteBuffer indices,
			CallbackInfoReturnable<Boolean> cir) {
		if (layer == ChunkSectionLayer.TRANSLUCENT || vertices == null || indices != null || !ArenaTerrain.active()
				|| ((ArenaUploads.Mesh) mesh).vanadium$order() == 0
				|| !SectionArena.fits(vertices.remaining(), layer.vertexFormat().getVertexSize())) return;
		cir.setReturnValue(ArenaUploads.of(this.this$0).add(this, mesh, layer, vertices));
	}

	@Inject(method = "createCompileTask", at = @At("RETURN"))
	private void vanadium$order(CallbackInfoReturnable<SectionRenderDispatcher.RenderSection.CompileTask> cir) {
		int order;
		synchronized (this) {
			order = ++this.vanadium$asked;
		}
		if ((Object) cir.getReturnValue() instanceof ArenaUploads.Ordered task) task.vanadium$order(order, this.sectionNode);
	}

	@Inject(method = "reset", at = @At("HEAD"))
	private void vanadium$forget(CallbackInfo ci) {
		synchronized (this) {
			this.vanadium$shown = ++this.vanadium$asked;
		}
	}

	/**
	 * A mesh can finish uploading after a newer one is shown: an empty one needs no upload. The game then
	 * goes back to the old one. The caller frees what this returns, so an outdated mesh hands back itself.
	 */
	@WrapMethod(method = "setSectionMesh")
	private SectionMesh vanadium$keepNewer(SectionMesh mesh, Operation<SectionMesh> original) {
		synchronized (this) {
			if (mesh instanceof ArenaUploads.Mesh ordered && ordered.vanadium$order() != 0) {
				if (this.vanadium$outdated(ordered)) return mesh;
				this.vanadium$shown = ordered.vanadium$order();
				ArenaUploads.of(this.this$0).finished(mesh);
			}
			return original.call(mesh);
		}
	}

	@Inject(method = "releaseSectionMesh", at = @At("HEAD"))
	private void vanadium$freed(SectionMesh mesh, CallbackInfo ci) {
		ArenaUploads.of(this.this$0).finished(mesh);
	}

	@Override
	public boolean vanadium$outdated(ArenaUploads.Mesh mesh) {
		synchronized (this) {
			return mesh.vanadium$order() < this.vanadium$shown;
		}
	}

	@Override
	public void vanadium$uploaded(CompiledSectionMesh mesh, ChunkSectionLayer layer) {
		mesh.setIndexBufferUploaded(layer);
		this.vertexBufferUploadCallback(mesh, layer);
	}

	@Override
	public void vanadium$drop(CompiledSectionMesh mesh) {
		this.releaseSectionMesh(mesh);
	}
}
