package com.vanadium.mixin.client.gui;

import com.vanadium.core.gui.AtlasRow;
import com.vanadium.core.gui.ModelIdentityKey;
import com.vanadium.platform.RenderPlatform;
import com.vanadium.render.gui.GuiAtlasSlotState;
import com.vanadium.render.gui.GuiItemBakingManager;
import com.vanadium.render.gui.GuiItemBatchAccess;
import com.vanadium.render.gui.GuiItemLayer;
import com.vanadium.render.gui.GuiRetainedFrameCache;
import com.vanadium.render.gui.GuiSlotLookup;
import com.vanadium.visuals.VisualsRuntime;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.PoseStack;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import net.minecraft.client.gui.render.DynamicAtlasAllocator;
import net.minecraft.client.gui.render.GuiItemAtlas;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiItemAtlas.class)
abstract class GuiItemAtlasMixin implements GuiItemBatchAccess {
	// SlotView's texture-view type moved packages in 26.3, so misses construct through a handle
	// typed with Object (as the cache compares it by identity only).
	@Unique private static final MethodHandle VANADIUM$NEW_SLOT_VIEW = vanadium$resolveSlotViewConstructor();

	@Shadow @Final private int textureSize;
	@Shadow @Final private int slotTextureSize;
	@Shadow @Final private GpuTextureView textureView;
	@Shadow @Final private GpuTextureView depthTextureView;

	// One SlotView per allocator slot, indexed y * slotsPerRow + x. A slot's coordinates are final
	// and so are the atlas texture view and sizes, so a slot's view never changes while the atlas
	// lives; the identity and UV checks on every hit only guard against that ever changing.
	@Unique private GuiItemAtlas.SlotView[] vanadium$slotViews;
	@Unique private DynamicAtlasAllocator.Slot vanadium$lastSlot;
	@Unique private TrackingItemStackRenderState vanadium$currentItem;
	@Unique private boolean vanadium$collecting;
	@Unique private boolean vanadium$rowClear;
	@Unique private boolean vanadium$rowUsesBlockLight;
	@Unique private final AtlasRow<ItemStackRenderState> vanadium$row =
		new AtlasRow<>(16, (x, y, row) -> drawToSlot(x, y, vanadium$rowClear, row.item(0)));

	@Shadow private void drawToSlot(int x, int y, boolean clear, ItemStackRenderState state) {
		throw new AssertionError();
	}

	@Override
	public void vanadium$beginItems() {
		vanadium$collecting = true;
	}

	@Override
	public void vanadium$endItems() {
		vanadium$collecting = false;
		vanadium$row.flush();
	}

	@WrapWithCondition(method = "getOrUpdate", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/render/GuiItemAtlas;drawToSlot(IIZLnet/minecraft/client/renderer/item/ItemStackRenderState;)V"))
	private boolean vanadium$drawImmediately(GuiItemAtlas atlas, int x, int y, boolean clear, ItemStackRenderState state) {
		if (!vanadium$collecting) return true;
		if (vanadium$fitsSlot(state)) {
			boolean blockLight = state.usesBlockLight();
			if (!vanadium$row.isEmpty() && (clear != vanadium$rowClear || blockLight != vanadium$rowUsesBlockLight)) {
				vanadium$row.flush();
			}
			vanadium$rowClear = clear;
			vanadium$rowUsesBlockLight = blockLight;
			vanadium$row.add(x, y, state);
			return false;
		}
		vanadium$row.flush();
		return true;
	}

	@Unique
	private static boolean vanadium$fitsSlot(ItemStackRenderState state) {
		if (state.isOversizedInGui() || VisualsRuntime.externalShadersActive()) return false;
		var access = (ItemStackRenderStateAccessor) state;
		int layers = access.vanadium$activeLayerCount();
		if (layers <= 0) return false;
		var layerArray = access.vanadium$layers();
		for (int i = 0; i < layers; i++) {
			if (((GuiItemLayer) layerArray[i]).vanadium$hasSpecialRenderer()) return false;
		}
		var box = state.getModelBoundingBox();
		return AtlasRow.fits(box.minX, box.minY, box.maxX, box.maxY);
	}

	/**
	 * Routes EVERY {@code GuiItemAtlas.drawToSlot} clear on Vulkan (batched rows AND unbatched
	 * special/3D/reclaimed items) through the atlas's existing {@code textureView}/{@code depthTextureView}
	 * with a scoped {@code RenderArea}, avoiding vanilla's per-slot {@code vkCreateImageView} /
	 * {@code vkDestroyImageView} churn and transfer-sync barrier flushes.
	 */
	@ModifyVariable(method = "drawToSlot", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private boolean vanadium$vulkanFastSlotClear(
		boolean clear,
		@Local(argsOnly = true, ordinal = 0) int x,
		@Local(argsOnly = true, ordinal = 1) int y
	) {
		if (clear && RenderPlatform.clearItemRow(textureView, depthTextureView,
				x * slotTextureSize, textureSize - (y + 1) * slotTextureSize,
				slotTextureSize * vanadium$row.width(), slotTextureSize)) {
			return false;
		}
		return clear;
	}

	// 26.3 adds a trailing argument and moves CommandEncoder. Both versions have
	// one rectangular clear in drawToSlot, with width at argument six.
	@ModifyArg(method = "drawToSlot", at = @At(value = "INVOKE", target = "clearColorAndDepthTextures"),
		index = 6, require = 1, allow = 1)
	private int vanadium$clearRowWidth(int width) {
		return width * vanadium$row.width();
	}

	@ModifyArg(method = "drawToSlot", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/systems/RenderSystem;enableScissorForRenderTypeDraws(IIII)V"), index = 2)
	private int vanadium$clipRowWidth(int width) {
		return width * vanadium$row.width();
	}

	@WrapOperation(method = "drawToSlot", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"))
	private void vanadium$submitRow(ItemStackRenderState first, PoseStack pose, SubmitNodeCollector collector,
			int light, int overlay, int outline, Operation<Void> original) {
		original.call(first, pose, collector, light, overlay, outline);
		// The atlas pose already scales a unit to the slot size and is popped after drawing.
		for (int i = 1; i < vanadium$row.width(); i++) {
			pose.translate(1f, 0f, 0f);
			original.call(vanadium$row.item(i), pose, collector, light, overlay, outline);
		}
	}

	@Unique
	private static MethodHandle vanadium$resolveSlotViewConstructor() {
		try {
			Class<?> viewType = GuiItemAtlas.SlotView.class.getRecordComponents()[0].getType();
			return MethodHandles.publicLookup()
				.findConstructor(GuiItemAtlas.SlotView.class,
					MethodType.methodType(void.class, viewType, float.class, float.class, float.class, float.class))
				.asType(MethodType.methodType(GuiItemAtlas.SlotView.class,
					Object.class, float.class, float.class, float.class, float.class));
		} catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	// Capture getOrUpdate's argument without @Local on the @Redirect below, avoiding MixinExtras's
	// per-call LocalRefImpl box allocation (8.4% = ~22 MB/5s in gui_pvp_hud).
	@ModifyVariable(method = "getOrUpdate", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private TrackingItemStackRenderState vanadium$captureCurrentItem(TrackingItemStackRenderState state) {
		this.vanadium$currentItem = state;
		return state;
	}

	@Redirect(
		method = "getOrUpdate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/DynamicAtlasAllocator;getOrAllocate(Ljava/lang/Object;Z)Lnet/minecraft/client/gui/render/DynamicAtlasAllocator$Slot;")
	)
	private DynamicAtlasAllocator.Slot vanadium$keepAnimatedSlots(
		DynamicAtlasAllocator<Object> allocator, Object key, boolean animated
	) {
		TrackingItemStackRenderState state = this.vanadium$currentItem;
		this.vanadium$currentItem = null;
		int plan = GuiItemBakingManager.plan(animated, state);
		boolean discard = GuiItemBakingManager.discardAfterFrame(plan, animated);
		DynamicAtlasAllocator.Slot slot = null;
		// the same state is drawn every frame of a tick: its key remembers the slot, so a still-valid slot
		// needs neither the key hash nor the map probe
		ModelIdentityKey memo = key instanceof ModelIdentityKey identity ? identity : null;
		if (memo != null && allocator instanceof GuiSlotLookup lookup
			&& memo.memoFor(allocator) instanceof DynamicAtlasAllocator.Slot remembered) {
			slot = lookup.vanadium$revalidate(remembered, key, discard);
		}
		if (slot == null) {
			slot = allocator.getOrAllocate(key, discard);
			if (memo != null && slot != null) {
				memo.remember(allocator, slot);
			}
		}
		GuiItemBakingManager.afterLookup(plan, slot, state);
		this.vanadium$lastSlot = slot;
		return slot;
	}

	/** Returns the slot's cached view instead of a new record on every HUD item draw (JFR: ~80 MB / 10 s). */
	@Redirect(
		method = "getOrUpdate",
		at = @At(value = "NEW", target = "net/minecraft/client/gui/render/GuiItemAtlas$SlotView"),
		require = 1
	)
	private GuiItemAtlas.SlotView vanadium$reuseSlotView(
		@Coerce Object textureView, float u0, float v0, float u1, float v1
	) {
		DynamicAtlasAllocator.Slot slot = this.vanadium$lastSlot;
		this.vanadium$lastSlot = null;
		if (slot == null) {
			return vanadium$newSlotView(textureView, u0, v0, u1, v1);
		}
		int perRow = this.slotTextureSize > 0 ? this.textureSize / this.slotTextureSize : 0;
		int index = slot.y() * perRow + slot.x();
		GuiItemAtlas.SlotView[] views = vanadium$slotViews;
		if (views == null && perRow > 0) {
			views = vanadium$slotViews = new GuiItemAtlas.SlotView[perRow * perRow];
		}
		if (views == null || slot.x() >= perRow || index < 0 || index >= views.length) {
			return vanadium$newSlotView(textureView, u0, v0, u1, v1);
		}
		GuiItemAtlas.SlotView cached = views[index];
		if (cached != null && cached.textureView() == textureView
			&& cached.u0() == u0 && cached.v0() == v0 && cached.u1() == u1 && cached.v1() == v1) {
			return cached;
		}
		cached = vanadium$newSlotView(textureView, u0, v0, u1, v1);
		views[index] = cached;
		return cached;
	}

	@Unique
	private static GuiItemAtlas.SlotView vanadium$newSlotView(Object textureView, float u0, float v0, float u1, float v1) {
		try {
			return (GuiItemAtlas.SlotView) VANADIUM$NEW_SLOT_VIEW.invokeExact(textureView, u0, v0, u1, v1);
		} catch (RuntimeException | Error e) {
			throw e;
		} catch (Throwable t) {
			throw new IllegalStateException(t);
		}
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void vanadium$dropSlotViews(CallbackInfo ci) {
		this.vanadium$lastSlot = null;
		this.vanadium$currentItem = null;
		GuiItemAtlas.SlotView[] views = vanadium$slotViews;
		if (views != null) {
			Arrays.fill(views, null);
			vanadium$slotViews = null;
		}
	}

	@ModifyReturnValue(method = "getOrUpdate", at = @At("RETURN"))
	private GuiItemAtlas.SlotView vanadium$recordSlotForRetainedGui(GuiItemAtlas.SlotView slotView) {
		GuiRetainedFrameCache.onAtlasSlotLookup(slotView);
		return slotView;
	}
}
