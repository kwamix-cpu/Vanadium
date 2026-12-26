package com.gauntlet.mixin.client.item;

import com.gauntlet.render.fastwrite.CachedItemQuadList;
import com.gauntlet.render.item.LayerSharedQuadsAccess;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Holds a zero-copy {@link CachedItemQuadList} reference on 26.2
 * {@link ItemStackRenderState.LayerRenderState}. Any caller that later invokes
 * {@code prepareQuadList()} to mutate the list triggers transparent copy-on-write materialization.
 */
@Mixin(ItemStackRenderState.LayerRenderState.class)
public abstract class LayerRenderStateSharedQuadsMixin implements LayerSharedQuadsAccess {
	@Shadow @Final private List<BakedQuad> quads;

	@Unique private @Nullable CachedItemQuadList gauntlet$sharedQuads;

	@Override
	public void gauntlet$setSharedQuads(CachedItemQuadList quads) {
		this.gauntlet$sharedQuads = quads;
	}

	@Override
	public List<BakedQuad> gauntlet$renderQuads() {
		return gauntlet$sharedQuads != null ? gauntlet$sharedQuads : quads;
	}

	@Inject(method = "clear", at = @At("HEAD"))
	private void gauntlet$clearSharedQuads(CallbackInfo ci) {
		this.gauntlet$sharedQuads = null;
	}

	@Inject(method = "prepareQuadList", at = @At("HEAD"))
	private void gauntlet$materializeOnMutate(CallbackInfoReturnable<List<BakedQuad>> cir) {
		CachedItemQuadList shared = this.gauntlet$sharedQuads;
		if (shared != null) {
			this.gauntlet$sharedQuads = null;
			if (!shared.isEmpty()) {
				this.quads.addAll(shared);
			}
		}
	}

	@WrapOperation(
		method = "submit",
		at = @At(
			value = "FIELD",
			target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState$LayerRenderState;quads:Ljava/util/List;",
			opcode = Opcodes.GETFIELD
		)
	)
	private List<BakedQuad> gauntlet$submitSharedQuads(
		ItemStackRenderState.LayerRenderState self,
		Operation<List<BakedQuad>> original
	) {
		CachedItemQuadList shared = this.gauntlet$sharedQuads;
		return shared != null ? shared : original.call(self);
	}
}
