package com.gauntlet.mixin.client.gui;

import com.gauntlet.core.gui.ModelIdentityKey;
import com.gauntlet.render.gui.GuiFeatures;
import com.gauntlet.render.gui.GuiItemStateReuseAccess;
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

	@Unique private ModelIdentityKey gauntlet$modelKey;
	@Unique private @Nullable GuiItemRenderState gauntlet$cachedGuiItemState;

	@Inject(method = "appendModelIdentityElement", at = @At("TAIL"))
	private void gauntlet$invalidateKey(Object element, CallbackInfo ci) {
		this.gauntlet$cachedGuiItemState = null;
		if (gauntlet$modelKey != null) {
			gauntlet$modelKey.elementAppended();
		}
	}

	@Override
	public @Nullable GuiItemRenderState gauntlet$cachedGuiItemState() {
		return this.gauntlet$cachedGuiItemState;
	}

	@Override
	public void gauntlet$setCachedGuiItemState(@Nullable GuiItemRenderState state) {
		this.gauntlet$cachedGuiItemState = state;
	}

	@ModifyReturnValue(method = "getModelIdentity", at = @At("RETURN"))
	private Object gauntlet$cachedKey(Object original) {
		if (!GuiFeatures.get().itemStateCache) {
			return original;
		}
		ModelIdentityKey key = gauntlet$modelKey;
		if (key == null) {
			key = new ModelIdentityKey(modelIdentityElements);
			gauntlet$modelKey = key;
		}
		return key;
	}
}
