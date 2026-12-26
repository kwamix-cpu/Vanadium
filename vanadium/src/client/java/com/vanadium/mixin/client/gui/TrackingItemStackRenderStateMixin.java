package com.vanadium.mixin.client.gui;

import com.vanadium.core.gui.ModelIdentityKey;
import com.vanadium.render.gui.GuiFeatures;
import com.vanadium.render.gui.GuiItemStateReuseAccess;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Vanilla returns the raw {@code ArrayList} of model-identity elements as the key that
 * {@code GuiRenderState}, {@code GuiItemAtlas} (via {@code DynamicAtlasAllocator}) and the oversized-item
 * renderers hash on every frame for every item, walking the whole list each time. The state now hands out
 * one {@link ModelIdentityKey} that wraps the same list with identical equality and a cached hash,
 * and caches the last immutable {@link GuiItemRenderState} for zero-allocation inventory/HUD slot replay.
 */
@Mixin(TrackingItemStackRenderState.class)
abstract class TrackingItemStackRenderStateMixin implements GuiItemStateReuseAccess {
	@Shadow @Final private List<Object> modelIdentityElements;

	@Unique private ModelIdentityKey vanadium$modelKey;
	@Unique private @Nullable GuiItemRenderState vanadium$cachedGuiItemState;

	@Inject(method = "appendModelIdentityElement", at = @At("TAIL"))
	private void vanadium$invalidateKey(Object element, CallbackInfo ci) {
		this.vanadium$cachedGuiItemState = null;
		if (vanadium$modelKey != null) {
			vanadium$modelKey.elementAppended();
		}
	}

	@Override
	public @Nullable GuiItemRenderState vanadium$cachedGuiItemState() {
		return this.vanadium$cachedGuiItemState;
	}

	@Override
	public void vanadium$setCachedGuiItemState(@Nullable GuiItemRenderState state) {
		this.vanadium$cachedGuiItemState = state;
	}

	@ModifyReturnValue(method = "getModelIdentity", at = @At("RETURN"))
	private Object vanadium$cachedKey(Object original) {
		if (!GuiFeatures.get().itemStateCache) {
			return original;
		}
		ModelIdentityKey key = vanadium$modelKey;
		if (key == null) {
			key = new ModelIdentityKey(modelIdentityElements);
			vanadium$modelKey = key;
		}
		return key;
	}
}
