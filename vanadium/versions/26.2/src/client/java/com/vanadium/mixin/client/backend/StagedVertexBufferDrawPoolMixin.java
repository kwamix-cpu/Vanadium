package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.StagedDrawExecuteInfoCache;
import com.vanadium.render.backend.StagedDrawFactory;
import com.vanadium.render.backend.StagedDrawSlicePool;
import com.vanadium.render.backend.StagedDrawVersionedAccess;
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
	@Unique private static final int VANADIUM$MAX_POOLED_DRAWS = 256;

	@Shadow @Final private List<StagedVertexBuffer.Draw> draws;

	@Unique private final ArrayList<StagedVertexBuffer.Draw> vanadium$drawPool = new ArrayList<>(32);
	@Unique private int vanadium$poolCursor;
	@Unique private boolean vanadium$poolActive;

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/ArrayList;"))
	private ArrayList<StagedVertexBuffer.Draw> vanadium$presizeDrawsList() {
		return new ArrayList<>(32);
	}

	@Redirect(
		method = "appendDraw(Lcom/mojang/blaze3d/vertex/VertexFormat;Lcom/mojang/blaze3d/PrimitiveTopology;Lcom/mojang/blaze3d/vertex/VertexSorting;)Lnet/minecraft/client/renderer/StagedVertexBuffer$Draw;",
		at = @At(value = "NEW", target = "net/minecraft/client/renderer/StagedVertexBuffer$Draw")
	)
	private StagedVertexBuffer.Draw vanadium$reuseOrCreateDraw(
		VertexFormat format,
		PrimitiveTopology topology,
		VertexSorting quadSorting
	) {
		if (!RenderSystem.isOnRenderThread()) {
			return vanadium$newVanillaDraw(format, topology, quadSorting);
		}
		if (!this.vanadium$poolActive) {
			this.vanadium$poolActive = true;
			this.vanadium$poolCursor = 0;
		}
		int idx = this.vanadium$poolCursor;
		if (idx < this.vanadium$drawPool.size()) {
			StagedVertexBuffer.Draw reused = this.vanadium$drawPool.get(idx);
			if (reused instanceof StagedDrawExecuteInfoCache cache && reused instanceof StagedDrawVersionedAccess ver) {
				this.vanadium$poolCursor = idx + 1;
				ver.vanadium$setFormatAndTopology(format, topology);
				cache.vanadium$prepareForReuse(quadSorting);
				return reused;
			}
		}
		StagedVertexBuffer.Draw fresh = vanadium$newVanillaDraw(format, topology, quadSorting);
		if (idx == this.vanadium$drawPool.size() && idx < VANADIUM$MAX_POOLED_DRAWS
				&& fresh instanceof StagedDrawExecuteInfoCache && fresh instanceof StagedDrawVersionedAccess) {
			this.vanadium$drawPool.add(fresh);
			this.vanadium$poolCursor = idx + 1;
		}
		return fresh;
	}

	@Unique
	private static StagedVertexBuffer.Draw vanadium$newVanillaDraw(
		VertexFormat format,
		PrimitiveTopology topology,
		VertexSorting quadSorting
	) {
		return StagedDrawFactory.create(format, topology, quadSorting);
	}

	@Inject(method = "endDraw", at = @At("HEAD"))
	private void vanadium$recycleDrawsOnEndDraw(CallbackInfo ci) {
		int n = this.draws.size();
		if (n == 0) {
			return;
		}
		for (int i = 0; i < n; i++) {
			StagedVertexBuffer.Draw draw = this.draws.get(i);
			if (draw instanceof StagedDrawExecuteInfoCache cache && draw instanceof StagedDrawVersionedAccess ver) {
				cache.vanadium$resetForPool();
				ver.vanadium$clearFormatAndTopology();
			} else if (draw instanceof StagedDrawSlicePool.ReleasableDraw releasable) {
				releasable.vanadium$releaseSliceList();
			}
		}
		this.vanadium$poolCursor = 0;
		this.vanadium$poolActive = false;
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$clearDrawPoolOnClose(CallbackInfo ci) {
		for (int i = 0, n = this.vanadium$drawPool.size(); i < n; i++) {
			StagedVertexBuffer.Draw draw = this.vanadium$drawPool.get(i);
			if (draw instanceof StagedDrawExecuteInfoCache cache) {
				cache.vanadium$clearExecuteInfoCache();
				cache.vanadium$resetForPool();
			}
			if (draw instanceof StagedDrawVersionedAccess ver) {
				ver.vanadium$clearFormatAndTopology();
			}
		}
		this.vanadium$drawPool.clear();
		this.vanadium$poolCursor = 0;
		this.vanadium$poolActive = false;
	}
}
