package com.gauntlet.mixin.client.item;

import com.gauntlet.render.item.CuboidAabbCacheOwner;
import com.gauntlet.render.item.ItemStackAabbAccess;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Allows single-layer {@code CuboidItemModelWrapper} items to stamp and populate their immutable
 * per-{@link ItemDisplayContext} model {@link AABB}, eliminating per-frame {@code visitExtents}
 * matrix transforms and {@code Vector3f}/{@code Pose}/{@code AABB.Builder} allocations on every
 * dropped item entity. Multi-layer items invalidate immediately when a second layer is added.
 */
@Mixin(ItemStackRenderState.class)
public abstract class ItemStackRenderStateAabbMixin implements ItemStackAabbAccess {
	@Shadow private int activeLayerCount;
	@Shadow private @Nullable AABB cachedModelBoundingBox;

	@Unique private @Nullable CuboidAabbCacheOwner gauntlet$aabbOwner;
	@Unique private @Nullable ItemDisplayContext gauntlet$aabbContext;

	@Inject(method = "clear", at = @At("HEAD"))
	private void gauntlet$clearAabbOwner(CallbackInfo ci) {
		this.gauntlet$aabbOwner = null;
		this.gauntlet$aabbContext = null;
	}

	@Inject(method = "newLayer", at = @At("HEAD"))
	private void gauntlet$invalidateOnMultiLayer(CallbackInfoReturnable<ItemStackRenderState.LayerRenderState> cir) {
		if (this.activeLayerCount > 0) {
			this.gauntlet$aabbOwner = null;
			this.gauntlet$aabbContext = null;
			this.cachedModelBoundingBox = null;
		}
	}

	@Override
	public void gauntlet$attachCuboidAabb(CuboidAabbCacheOwner owner, ItemDisplayContext context, @Nullable AABB cached) {
		if (this.activeLayerCount != 1) {
			this.gauntlet$aabbOwner = null;
			this.gauntlet$aabbContext = null;
			return;
		}
		if (cached != null) {
			this.cachedModelBoundingBox = cached;
			this.gauntlet$aabbOwner = null;
			this.gauntlet$aabbContext = null;
		} else {
			this.gauntlet$aabbOwner = owner;
			this.gauntlet$aabbContext = context;
		}
	}

	@Inject(method = "getModelBoundingBox", at = @At("RETURN"))
	private void gauntlet$storeComputedAabb(CallbackInfoReturnable<AABB> cir) {
		CuboidAabbCacheOwner owner = this.gauntlet$aabbOwner;
		if (owner != null) {
			ItemDisplayContext ctx = this.gauntlet$aabbContext;
			this.gauntlet$aabbOwner = null;
			this.gauntlet$aabbContext = null;
			if (this.activeLayerCount == 1 && ctx != null) {
				AABB computed = cir.getReturnValue();
				if (computed != null) {
					owner.gauntlet$putCachedAabb(ctx, computed);
				}
			}
		}
	}
}
