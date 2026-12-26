package com.gauntlet.mixin.client.terrain;

import com.gauntlet.GauntletCommon;
import com.gauntlet.render.terrain.FlatGraphAccess;
import com.gauntlet.render.terrain.FlatSectionGraph;
import com.gauntlet.render.terrain.RotatingSectionStorageFastAccess;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.client.renderer.Octree;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

@Mixin(SectionOcclusionGraph.class)
abstract class SectionOcclusionGraphFlatMixin implements FlatGraphAccess {
	@Shadow private boolean needsFullUpdate;
	@Shadow @Final private AtomicBoolean needsFrustumUpdate;
	@Shadow @Final private LongOpenHashSet emptySections;
	@Shadow @Final private LongOpenHashSet loadedChunks;
	@Shadow private static Frustum offsetFrustum(Frustum frustum) { throw new AssertionError(); }
	@Shadow private void scheduleFullUpdate(CameraRenderState camera) { throw new AssertionError(); }
	@Shadow private void runPartialUpdate(CameraRenderState camera, LongSet loadedExpected) { throw new AssertionError(); }
	@Unique private volatile FlatSectionGraph gauntlet$graph;

	@Override
	public FlatSectionGraph gauntlet$flatGraph() {
		return gauntlet$graph;
	}

	@Inject(method = "waitAndReset", at = @At("HEAD"))
	private void gauntlet$close(ViewArea area, CallbackInfo ci) {
		FlatSectionGraph old = gauntlet$graph;
		gauntlet$graph = null;
		if (old != null) old.close();
	}

	@Inject(method = "waitAndReset", at = @At("RETURN"))
	private void gauntlet$attach(ViewArea area, CallbackInfo ci) {
		var cfg = GauntletCommon.config();
		if (cfg.terrainFastOcclusionGraph && cfg.terrainAsyncGraphUpdates && cfg.terrainFastFrustumAndGrid
				&& area instanceof ViewAreaStorageAccessor view
				&& (Object) view.gauntlet$sectionStorage() instanceof RotatingSectionStorageFastAccess storage
				&& storage.gauntlet$values() != null) {
			gauntlet$graph = new FlatSectionGraph((SectionOcclusionGraph) (Object) this, storage);
		}
	}

	// Keep the vanilla load/empty diffs, camera-capture check and movement/FOV/smartCull invalidation.
	@Redirect(method = "update", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/SectionOcclusionGraph;scheduleFullUpdate(Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V"))
	private void gauntlet$full(SectionOcclusionGraph owner, CameraRenderState camera) {
		if (gauntlet$graph == null) scheduleFullUpdate(camera);
	}

	@Redirect(method = "update", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/SectionOcclusionGraph;runPartialUpdate(Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lit/unimi/dsi/fastutil/longs/LongSet;)V"))
	private void gauntlet$update(SectionOcclusionGraph owner, CameraRenderState camera, LongSet loadedExpected) {
		FlatSectionGraph graph = gauntlet$graph;
		if (graph == null) {
			runPartialUpdate(camera, loadedExpected);
			return;
		}
		try {
			needsFullUpdate = graph.update(camera, needsFullUpdate, loadedExpected,
				emptySections, loadedChunks, needsFrustumUpdate);
		} catch (RuntimeException | LinkageError e) {
			gauntlet$graph = null;
			graph.close();
			needsFullUpdate = true;
			GauntletCommon.LOGGER.warn("Falling back to vanilla section visibility", e);
			scheduleFullUpdate(camera);
			runPartialUpdate(camera, loadedExpected);
		}
	}

	// Do not cancel schedulePropagationFrom. 26.3+ also retires transient blocks here.
	@Redirect(method = "schedulePropagationFrom", require = 2, at = @At(value = "INVOKE",
		target = "Ljava/util/concurrent/BlockingQueue;add(Ljava/lang/Object;)Z"))
	private boolean gauntlet$queue(BlockingQueue<RenderSection> queue, Object value) {
		FlatSectionGraph graph = gauntlet$graph;
		if (graph == null) return queue.add((RenderSection) value);
		graph.schedule((RenderSection) value);
		return true;
	}

	@ModifyReturnValue(method = "expectedChunks", at = @At("RETURN"))
	private LongCollection gauntlet$expected(LongCollection original) {
		FlatSectionGraph graph = gauntlet$graph;
		return graph != null ? graph.expectedChunks() : original;
	}

	@Inject(method = "addSectionsInFrustum", at = @At("HEAD"), cancellable = true)
	private void gauntlet$collect(Frustum frustum, List<RenderSection> visible, List<RenderSection> nearby, CallbackInfo ci) {
		FlatSectionGraph graph = gauntlet$graph;
		if (graph != null) {
			graph.append(offsetFrustum(frustum), visible, nearby);
			ci.cancel();
		}
	}

	@Inject(method = "getNode", at = @At("HEAD"), cancellable = true)
	private void gauntlet$node(RenderSection section, CallbackInfoReturnable<SectionOcclusionGraph.Node> cir) {
		FlatSectionGraph graph = gauntlet$graph;
		if (graph != null) cir.setReturnValue(graph.debugNode(section));
	}

	@Inject(method = "getOctree", at = @At("HEAD"), cancellable = true)
	private void gauntlet$tree(CallbackInfoReturnable<Octree> cir) {
		FlatSectionGraph graph = gauntlet$graph;
		if (graph != null) cir.setReturnValue(graph.debugTree());
	}
}
