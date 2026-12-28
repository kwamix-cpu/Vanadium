package com.vanadium.mixin.client.culling;

import com.vanadium.render.culling.RenderStatePool;
import com.vanadium.render.culling.ShadowPiecesListPool;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Borrows {@link EntityRenderState#shadowPieces} from {@link ShadowPiecesListPool} on the render
 * thread and detaches the field to a fresh empty list when recycled at frame reset so no stale
 * reference can alias a pooled list. When {@link RenderStatePool} claims the entire state for
 * reuse, ownership transfers to {@link RenderStatePool} so the backing {@code ArrayList} stays
 * attached and is cleared in place.
 */
@Mixin(EntityRenderState.class)
abstract class EntityRenderStateShadowPoolMixin implements ShadowPiecesListPool.Releasable, RenderStatePool.EntityStatePoolOwnership {
	@Shadow @Final @Mutable public List<EntityRenderState.ShadowPiece> shadowPieces;

	@Unique private boolean vanadium$shadowListPooled;
	@Unique private boolean vanadium$poolable;

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/ArrayList;"))
	private ArrayList<EntityRenderState.ShadowPiece> vanadium$borrowShadowPiecesList() {
		if (ShadowPiecesListPool.isRenderThread()) {
			this.vanadium$shadowListPooled = true;
			return ShadowPiecesListPool.borrow();
		}
		return new ArrayList<>(16);
	}

	@Override
	public void vanadium$allowPooling() {
		this.vanadium$poolable = true;
	}

	@Override
	public boolean vanadium$claimForRenderStatePool() {
		if (!this.vanadium$poolable || !(this.shadowPieces instanceof ArrayList<?>)) {
			return false;
		}
		// Transfer list ownership to the pooled EntityRenderState so ShadowPiecesListPool never detaches it.
		this.vanadium$shadowListPooled = false;
		return true;
	}

	@Override
	public void vanadium$releaseShadowPieces() {
		if (this.vanadium$shadowListPooled && ShadowPiecesListPool.isRenderThread()) {
			this.vanadium$shadowListPooled = false;
			List<EntityRenderState.ShadowPiece> list = this.shadowPieces;
			// Mutable: another mod may keep the state and extract into it again.
			this.shadowPieces = new ArrayList<>(0);
			ShadowPiecesListPool.recycle(list);
		}
	}
}
