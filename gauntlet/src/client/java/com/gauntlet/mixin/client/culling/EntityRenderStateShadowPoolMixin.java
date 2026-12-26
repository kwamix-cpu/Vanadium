package com.gauntlet.mixin.client.culling;

import com.gauntlet.render.culling.RenderStatePool;
import com.gauntlet.render.culling.ShadowPiecesListPool;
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
 * thread and detaches the field to {@code List.of()} when recycled at frame reset so no stale
 * reference can alias a pooled list. When {@link RenderStatePool} claims the entire state for
 * reuse, ownership transfers to {@link RenderStatePool} so the backing {@code ArrayList} stays
 * attached and is cleared in place.
 */
@Mixin(EntityRenderState.class)
abstract class EntityRenderStateShadowPoolMixin implements ShadowPiecesListPool.Releasable, RenderStatePool.EntityStatePoolOwnership {
	@Shadow @Final @Mutable public List<EntityRenderState.ShadowPiece> shadowPieces;

	@Unique private boolean gauntlet$shadowListPooled;
	@Unique private boolean gauntlet$poolable;

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "()Ljava/util/ArrayList;"))
	private ArrayList<EntityRenderState.ShadowPiece> gauntlet$borrowShadowPiecesList() {
		if (ShadowPiecesListPool.isRenderThread()) {
			this.gauntlet$shadowListPooled = true;
			return ShadowPiecesListPool.borrow();
		}
		return new ArrayList<>();
	}

	@Override
	public void gauntlet$allowPooling() {
		this.gauntlet$poolable = true;
	}

	@Override
	public boolean gauntlet$claimForRenderStatePool() {
		if (!this.gauntlet$poolable || !(this.shadowPieces instanceof ArrayList<?>)) {
			return false;
		}
		// Transfer list ownership to the pooled EntityRenderState so ShadowPiecesListPool never detaches it.
		this.gauntlet$shadowListPooled = false;
		return true;
	}

	@Override
	public void gauntlet$releaseShadowPieces() {
		if (this.gauntlet$shadowListPooled && ShadowPiecesListPool.isRenderThread()) {
			this.gauntlet$shadowListPooled = false;
			List<EntityRenderState.ShadowPiece> list = this.shadowPieces;
			this.shadowPieces = List.of();
			ShadowPiecesListPool.recycle(list);
		}
	}
}
