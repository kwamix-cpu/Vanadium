package com.vanadium.mixin.client.culling;

import com.vanadium.render.culling.RenderStatePool;
import it.unimi.dsi.fastutil.objects.Reference2ByteOpenHashMap;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reuses verified vanilla {@link BlockEntityRenderState} instances (chests, beds) from
 * {@link RenderStatePool} during {@code LevelExtractor} block-entity extraction.
 */
@Mixin(BlockEntityRenderDispatcher.class)
abstract class BlockEntityRenderDispatcherPoolMixin {
	@Unique private final Reference2ByteOpenHashMap<BlockEntityRenderer<?, ?>> vanadium$slots = new Reference2ByteOpenHashMap<>();
	@Unique private BlockEntityRenderer<?, ?> vanadium$lastRenderer;
	@Unique private byte vanadium$lastSlot = -1;

	@Inject(method = "onResourceManagerReload", at = @At("HEAD"))
	private void vanadium$clearRendererSlots(CallbackInfo ci) {
		vanadium$lastRenderer = null;
		vanadium$lastSlot = -1;
		vanadium$slots.clear();
	}

	@Redirect(
		method = "tryExtractRenderState",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;createRenderState()Lnet/minecraft/client/renderer/blockentity/state/BlockEntityRenderState;"
		)
	)
	private BlockEntityRenderState vanadium$borrowOrCreateBeState(BlockEntityRenderer<?, ?> renderer) {
		if (!RenderStatePool.isBlockEntityExtractActive()) {
			return renderer.createRenderState();
		}
		byte slot = vanadium$lastSlot;
		if (renderer != vanadium$lastRenderer) {
			slot = vanadium$slots.getOrDefault(renderer, (byte) -2);
			if (slot == -2) {
				BlockEntityRenderState created = renderer.createRenderState();
				if (created != null) {
					slot = RenderStatePool.resolveBlockEntityPoolSlot(renderer.getClass(), created.getClass());
					vanadium$slots.put(renderer, slot);
					vanadium$lastRenderer = renderer;
					vanadium$lastSlot = slot;
				}
				return created;
			}
			vanadium$lastRenderer = renderer;
			vanadium$lastSlot = slot;
		}
		BlockEntityRenderState pooled = slot >= 0 ? RenderStatePool.borrowBlockEntity(slot) : null;
		return pooled != null ? pooled : renderer.createRenderState();
	}
}
