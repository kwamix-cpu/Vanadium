package com.vanadium.mixin.client.backend;

import com.vanadium.render.pacing.FrameStallDiagnostics;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Consecutive wall-time intervals. Time the caller so cancelled vanilla methods are covered too. */
@Mixin(LevelRenderer.class)
abstract class WorldTimingMixin {
	@Inject(method = "render", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/LevelRenderer;submitFeatures(Lnet/minecraft/client/renderer/state/level/LevelRenderState;Lnet/minecraft/client/renderer/SubmitNodeCollector;Z)V"), require = 0)
	private void vanadium$submitStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("submit");
	}

	@Inject(method = "render", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;prepareFrame(Lnet/minecraft/client/renderer/SubmitNodeStorage;)Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"), require = 0)
	private void vanadium$prepareStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("prepare");
	}

	@Inject(method = "render", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
		target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;prepareFrame(Lnet/minecraft/client/renderer/SubmitNodeStorage;)Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"), require = 0)
	private void vanadium$targetsStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("targets");
	}

	@Inject(method = "render", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/LevelRenderer;prepareChunkRenders(Lorg/joml/Matrix4fc;)Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;"), require = 0)
	private void vanadium$chunksStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("chunks");
	}

	@Inject(method = "render", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
		target = "Lnet/minecraft/client/renderer/LevelRenderer;prepareChunkRenders(Lorg/joml/Matrix4fc;)Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;"), require = 0)
	private void vanadium$buildGraphStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("buildGraph");
	}

	@Inject(method = "render", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;execute(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder$Inspector;)V"), require = 0)
	private void vanadium$graphStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("graph");
	}

	@Inject(method = "render", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
		target = "Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;execute(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder$Inspector;)V"), require = 0)
	private void vanadium$cleanupStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("cleanup");
	}

	@Inject(method = "render", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/LevelRenderer;compileSections(Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V"), require = 0)
	private void vanadium$compileSectionsStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("compileSections");
	}

	@Inject(method = "render", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;lock()V"), require = 0)
	private void vanadium$copyLockStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("copyLock");
	}

	@Inject(method = "render", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;uploadTerrainBuffersToGpu()V"), require = 0)
	private void vanadium$uploadStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("upload");
	}

	@Inject(method = "render", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/SectionOcclusionGraph;update(Lnet/minecraft/client/renderer/state/level/CameraRenderState;ILnet/minecraft/client/renderer/state/level/ChunkLoadingRenderState;)V"), require = 0)
	private void vanadium$occlusionStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("occlusion");
	}

	@Inject(method = "render", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
		target = "Lnet/minecraft/client/renderer/SectionOcclusionGraph;update(Lnet/minecraft/client/renderer/state/level/CameraRenderState;ILnet/minecraft/client/renderer/state/level/ChunkLoadingRenderState;)V"), require = 0)
	private void vanadium$levelEndStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("levelEnd");
	}

	@Inject(method = "render", at = @At("RETURN"), require = 0)
	private void vanadium$afterLevelStage(CallbackInfo ci) {
		FrameStallDiagnostics.worldStage("afterLevel");
	}
}
