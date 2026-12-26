package com.vanadium.mixin.client.culling;

import com.vanadium.render.culling.RenderStatePool;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Reuses verified vanilla {@link EntityRenderState} instances from {@link RenderStatePool} during
 * {@code LevelExtractor} world entity extraction, eliminating ~30%+ of Render-thread heap churn
 * in dense entity scenes while leaving GUI/PiP and modded renderers untouched.
 */
@Mixin(EntityRenderer.class)
abstract class EntityRendererStatePoolMixin {
	@Unique private static final byte VANADIUM$SLOT_UNRESOLVED = -2;
	@Unique private byte vanadium$poolSlot = VANADIUM$SLOT_UNRESOLVED;

	@Redirect(
		method = "createRenderState(Lnet/minecraft/world/entity/Entity;F)Lnet/minecraft/client/renderer/entity/state/EntityRenderState;",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;createRenderState()Lnet/minecraft/client/renderer/entity/state/EntityRenderState;"
		)
	)
	private EntityRenderState vanadium$borrowOrCreateRenderState(EntityRenderer<?, ?> renderer) {
		byte slot = this.vanadium$poolSlot;
		if (slot >= 0) {
			EntityRenderState pooled = RenderStatePool.borrowEntity(slot);
			if (pooled != null) {
				return RenderStatePool.begin(pooled, slot);
			}
			return RenderStatePool.begin(renderer.createRenderState(), slot);
		}
		if (slot == VANADIUM$SLOT_UNRESOLVED && RenderStatePool.isEntityExtractActive()) {
			EntityRenderState created = renderer.createRenderState();
			if (created != null) {
				this.vanadium$poolSlot = RenderStatePool.resolveEntityPoolSlot(renderer.getClass(), created.getClass());
			}
			return RenderStatePool.begin(created, this.vanadium$poolSlot);
		}
		return RenderStatePool.begin(renderer.createRenderState(), -1);
	}
}
