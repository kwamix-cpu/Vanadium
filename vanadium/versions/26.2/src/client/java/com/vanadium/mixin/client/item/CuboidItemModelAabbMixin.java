package com.vanadium.mixin.client.item;

import com.vanadium.render.item.CuboidAabbCacheOwner;
import com.vanadium.render.item.ItemStackAabbAccess;
import com.vanadium.render.item.TickInvariantItemModel;
import java.util.List;
import net.minecraft.client.color.item.ItemTintSource;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Caches the immutable per-{@link ItemDisplayContext} bounding box of a
 * {@link CuboidItemModelWrapper} so repeated dropped/held item extractions reuse the exact
 * {@link AABB} computed by vanilla without re-running {@code visitExtents()}, and classifies
 * whether its tint sources are purely stack/constant-derived for cross-tick GUI state caching.
 */
@Mixin(CuboidItemModelWrapper.class)
public abstract class CuboidItemModelAabbMixin implements CuboidAabbCacheOwner, TickInvariantItemModel {
	@Shadow @Final private List<ItemTintSource> tints;

	@Unique private static final int VANADIUM$DISPLAY_CONTEXT_COUNT = ItemDisplayContext.values().length;
	@Unique private @Nullable AABB @Nullable [] vanadium$cachedAabbs;
	@Unique private boolean vanadium$tickInvariant;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void vanadium$classifyTickInvariance(CallbackInfo ci) {
		List<ItemTintSource> list = this.tints;
		if (list == null || list.isEmpty()) {
			this.vanadium$tickInvariant = true;
			return;
		}
		boolean pure = true;
		for (int i = 0, n = list.size(); i < n; i++) {
			ItemTintSource src = list.get(i);
			if (src == null) {
				pure = false;
				break;
			}
			// Every vanilla ItemTintSource except TeamColor derives solely from stack components or constants.
			String cls = src.getClass().getName();
			if (!cls.startsWith("net.minecraft.client.color.item.") || cls.endsWith(".TeamColor")) {
				pure = false;
				break;
			}
		}
		this.vanadium$tickInvariant = pure;
	}

	@Override
	public boolean vanadium$isTickInvariant() {
		return this.vanadium$tickInvariant;
	}

	@Override
	public @Nullable AABB vanadium$getCachedAabb(ItemDisplayContext context) {
		AABB[] arr = this.vanadium$cachedAabbs;
		return arr != null ? arr[context.ordinal()] : null;
	}

	@Override
	public void vanadium$putCachedAabb(ItemDisplayContext context, AABB aabb) {
		AABB[] arr = this.vanadium$cachedAabbs;
		if (arr == null) {
			arr = new AABB[VANADIUM$DISPLAY_CONTEXT_COUNT];
			this.vanadium$cachedAabbs = arr;
		}
		arr[context.ordinal()] = aabb;
	}

	@Inject(method = "update", at = @At("RETURN"))
	private void vanadium$stampCachedAabb(
		ItemStackRenderState state,
		ItemStack stack,
		ItemModelResolver resolver,
		ItemDisplayContext displayContext,
		ClientLevel level,
		ItemOwner owner,
		int seed,
		CallbackInfo ci
	) {
		if (displayContext != null && (Object) state instanceof ItemStackAabbAccess access) {
			access.vanadium$attachCuboidAabb(this, displayContext, vanadium$getCachedAabb(displayContext));
		}
	}
}
