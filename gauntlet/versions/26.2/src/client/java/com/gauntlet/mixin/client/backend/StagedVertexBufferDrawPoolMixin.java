package com.gauntlet.mixin.client.backend;

import com.gauntlet.render.backend.StagedDrawExecuteInfoCache;
import com.gauntlet.render.backend.StagedDrawFactory;
import com.gauntlet.render.backend.StagedDrawSlicePool;
import com.gauntlet.render.backend.StagedDrawVersionedAccess;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Recycles {@code StagedVertexBuffer$Draw} instances in FIFO order per {@link StagedVertexBuffer}
 * on the render thread across {@code endDraw()} boundaries (up to 256 draws), eliminating
 * per-frame {@code StagedVertexBuffer$Draw} heap churn and preserving deterministic draw identity
 * so {@code GuiRenderer$Draw} and 4-slot {@code ExecuteInfo} caches hit across frames.
 */
@Mixin(StagedVertexBuffer.class)
abstract class StagedVertexBufferDrawPoolMixin {
	@Unique private static final int GAUNTLET$MAX_POOLED_DRAWS = 256;

	@Shadow @Final private List<StagedVertexBuffer.Draw> draws;

	@Unique private final ArrayList<StagedVertexBuffer.Draw> gauntlet$drawPool = new ArrayList<>(32);
	@Unique private int gauntlet$poolCursor;
	@Unique private boolean gauntlet$poolActive;

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/ArrayList;"))
	private ArrayList<StagedVertexBuffer.Draw> gauntlet$presizeDrawsList() {
		return new ArrayList<>(32);
	}

	@Redirect(
		method = "appendDraw(Lcom/mojang/blaze3d/vertex/VertexFormat;Lcom/mojang/blaze3d/PrimitiveTopology;Lcom/mojang/blaze3d/vertex/VertexSorting;)Lnet/minecraft/client/renderer/StagedVertexBuffer$Draw;",
		at = @At(value = "NEW", target = "net/minecraft/client/renderer/StagedVertexBuffer$Draw")
	)
	private StagedVertexBuffer.Draw gauntlet$reuseOrCreateDraw(
		VertexFormat format,
		PrimitiveTopology topology,
		VertexSorting quadSorting
	) {
		if (!RenderSystem.isOnRenderThread()) {
			return gauntlet$newVanillaDraw(format, topology, quadSorting);
		}
		if (!this.gauntlet$poolActive) {
			this.gauntlet$poolActive = true;
			this.gauntlet$poolCursor = 0;
		}
		int idx = this.gauntlet$poolCursor;
		if (idx < this.gauntlet$drawPool.size()) {
			StagedVertexBuffer.Draw reused = this.gauntlet$drawPool.get(idx);
			if (reused instanceof StagedDrawExecuteInfoCache cache && reused instanceof StagedDrawVersionedAccess ver) {
				this.gauntlet$poolCursor = idx + 1;
				ver.gauntlet$setFormatAndTopology(format, topology);
				cache.gauntlet$prepareForReuse(quadSorting);
				return reused;
			}
		}
		StagedVertexBuffer.Draw fresh = gauntlet$newVanillaDraw(format, topology, quadSorting);
		if (idx == this.gauntlet$drawPool.size() && idx < GAUNTLET$MAX_POOLED_DRAWS
				&& fresh instanceof StagedDrawExecuteInfoCache && fresh instanceof StagedDrawVersionedAccess) {
			this.gauntlet$drawPool.add(fresh);
			this.gauntlet$poolCursor = idx + 1;
		}
		return fresh;
	}

	@Unique
	private static StagedVertexBuffer.Draw gauntlet$newVanillaDraw(
		VertexFormat format,
		PrimitiveTopology topology,
		VertexSorting quadSorting
	) {
		return StagedDrawFactory.create(format, topology, quadSorting);
	}

	@Inject(method = "endDraw", at = @At("HEAD"))
	private void gauntlet$recycleDrawsOnEndDraw(CallbackInfo ci) {
		int n = this.draws.size();
		if (n == 0) {
			return;
		}
		for (int i = 0; i < n; i++) {
			StagedVertexBuffer.Draw draw = this.draws.get(i);
			if (draw instanceof StagedDrawExecuteInfoCache cache && draw instanceof StagedDrawVersionedAccess ver) {
				cache.gauntlet$resetForPool();
				ver.gauntlet$clearFormatAndTopology();
			} else if (draw instanceof StagedDrawSlicePool.ReleasableDraw releasable) {
				releasable.gauntlet$releaseSliceList();
			}
		}
		this.gauntlet$poolCursor = 0;
		this.gauntlet$poolActive = false;
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void gauntlet$clearDrawPoolOnClose(CallbackInfo ci) {
		for (int i = 0, n = this.gauntlet$drawPool.size(); i < n; i++) {
			StagedVertexBuffer.Draw draw = this.gauntlet$drawPool.get(i);
			if (draw instanceof StagedDrawExecuteInfoCache cache) {
				cache.gauntlet$clearExecuteInfoCache();
				cache.gauntlet$resetForPool();
			}
			if (draw instanceof StagedDrawVersionedAccess ver) {
				ver.gauntlet$clearFormatAndTopology();
			}
		}
		this.gauntlet$drawPool.clear();
		this.gauntlet$poolCursor = 0;
		this.gauntlet$poolActive = false;
	}
}
