package com.gauntlet.mixin.client.gui;

import com.gauntlet.core.gui.AtlasRow;
import com.gauntlet.core.gui.ModelIdentityKey;
import com.gauntlet.platform.RenderPlatform;
import com.gauntlet.render.gui.GuiAtlasSlotState;
import com.gauntlet.render.gui.GuiItemBakingManager;
import com.gauntlet.render.gui.GuiItemBatchAccess;
import com.gauntlet.render.gui.GuiItemLayer;
import com.gauntlet.render.gui.GuiRetainedFrameCache;
import com.gauntlet.render.gui.GuiSlotLookup;
import com.gauntlet.visuals.VisualsRuntime;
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
	@Unique private static final MethodHandle GAUNTLET$NEW_SLOT_VIEW = gauntlet$resolveSlotViewConstructor();

	@Shadow @Final private int textureSize;
	@Shadow @Final private int slotTextureSize;
	@Shadow @Final private GpuTextureView textureView;
	@Shadow @Final private GpuTextureView depthTextureView;

	// One SlotView per allocator slot, indexed y * slotsPerRow + x. A slot's coordinates are final
	// and so are the atlas texture view and sizes, so a slot's view never changes while the atlas
	// lives; the identity and UV checks on every hit only guard against that ever changing.
	@Unique private GuiItemAtlas.SlotView[] gauntlet$slotViews;
	@Unique private DynamicAtlasAllocator.Slot gauntlet$lastSlot;
	@Unique private TrackingItemStackRenderState gauntlet$currentItem;
	@Unique private boolean gauntlet$collecting;
	@Unique private boolean gauntlet$rowClear;
	@Unique private boolean gauntlet$rowUsesBlockLight;
	@Unique private final AtlasRow<ItemStackRenderState> gauntlet$row =
		new AtlasRow<>(16, (x, y, row) -> drawToSlot(x, y, gauntlet$rowClear, row.item(0)));

	@Shadow private void drawToSlot(int x, int y, boolean clear, ItemStackRenderState state) {
		throw new AssertionError();
	}

	@Override
	public void gauntlet$beginItems() {
		gauntlet$collecting = true;
	}

	@Override
	public void gauntlet$endItems() {
		gauntlet$collecting = false;
		gauntlet$row.flush();
	}

	@WrapWithCondition(method = "getOrUpdate", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/render/GuiItemAtlas;drawToSlot(IIZLnet/minecraft/client/renderer/item/ItemStackRenderState;)V"))
	private boolean gauntlet$drawImmediately(GuiItemAtlas atlas, int x, int y, boolean clear, ItemStackRenderState state) {
		if (!gauntlet$collecting) return true;
		if (gauntlet$fitsSlot(state)) {
			boolean blockLight = state.usesBlockLight();
			if (!gauntlet$row.isEmpty() && (clear != gauntlet$rowClear || blockLight != gauntlet$rowUsesBlockLight)) {
				gauntlet$row.flush();
			}
			gauntlet$rowClear = clear;
			gauntlet$rowUsesBlockLight = blockLight;
			gauntlet$row.add(x, y, state);
			return false;
		}
		gauntlet$row.flush();
		return true;
	}

	@Unique
	private static boolean gauntlet$fitsSlot(ItemStackRenderState state) {
		if (state.isOversizedInGui() || VisualsRuntime.externalShadersActive()) return false;
		var access = (ItemStackRenderStateAccessor) state;
		int layers = access.gauntlet$activeLayerCount();
		if (layers <= 0) return false;
		var layerArray = access.gauntlet$layers();
		for (int i = 0; i < layers; i++) {
			if (((GuiItemLayer) layerArray[i]).gauntlet$hasSpecialRenderer()) return false;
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
	private boolean gauntlet$vulkanFastSlotClear(
		boolean clear,
		@Local(argsOnly = true, ordinal = 0) int x,
		@Local(argsOnly = true, ordinal = 1) int y
	) {
		if (clear && RenderPlatform.clearItemRow(textureView, depthTextureView,
				x * slotTextureSize, textureSize - (y + 1) * slotTextureSize,
				slotTextureSize * gauntlet$row.width(), slotTextureSize)) {
			return false;
		}
		return clear;
	}

	// 26.3 adds a trailing argument and moves CommandEncoder. Both versions have
	// one rectangular clear in drawToSlot, with width at argument six.
	@ModifyArg(method = "drawToSlot", at = @At(value = "INVOKE", target = "clearColorAndDepthTextures"),
		index = 6, require = 1, allow = 1)
	private int gauntlet$clearRowWidth(int width) {
		return width * gauntlet$row.width();
	}

	@ModifyArg(method = "drawToSlot", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/systems/RenderSystem;enableScissorForRenderTypeDraws(IIII)V"), index = 2)
	private int gauntlet$clipRowWidth(int width) {
		return width * gauntlet$row.width();
	}

	@WrapOperation(method = "drawToSlot", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"))
	private void gauntlet$submitRow(ItemStackRenderState first, PoseStack pose, SubmitNodeCollector collector,
			int light, int overlay, int outline, Operation<Void> original) {
		original.call(first, pose, collector, light, overlay, outline);
		// The atlas pose already scales a unit to the slot size and is popped after drawing.
		for (int i = 1; i < gauntlet$row.width(); i++) {
			pose.translate(1f, 0f, 0f);
			original.call(gauntlet$row.item(i), pose, collector, light, overlay, outline);
		}
	}

	@Unique
	private static MethodHandle gauntlet$resolveSlotViewConstructor() {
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
	private TrackingItemStackRenderState gauntlet$captureCurrentItem(TrackingItemStackRenderState state) {
		this.gauntlet$currentItem = state;
		return state;
	}

	@Redirect(
		method = "getOrUpdate",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/DynamicAtlasAllocator;getOrAllocate(Ljava/lang/Object;Z)Lnet/minecraft/client/gui/render/DynamicAtlasAllocator$Slot;")
	)
	private DynamicAtlasAllocator.Slot gauntlet$keepAnimatedSlots(
		DynamicAtlasAllocator<Object> allocator, Object key, boolean animated
	) {
		TrackingItemStackRenderState state = this.gauntlet$currentItem;
		this.gauntlet$currentItem = null;
		int plan = GuiItemBakingManager.plan(animated, state);
		boolean discard = GuiItemBakingManager.discardAfterFrame(plan, animated);
		DynamicAtlasAllocator.Slot slot = null;
		// the same state is drawn every frame of a tick: its key remembers the slot, so a still-valid slot
		// needs neither the key hash nor the map probe
		ModelIdentityKey memo = key instanceof ModelIdentityKey identity ? identity : null;
		if (memo != null && allocator instanceof GuiSlotLookup lookup
			&& memo.memoFor(allocator) instanceof DynamicAtlasAllocator.Slot remembered) {
			slot = lookup.gauntlet$revalidate(remembered, key, discard);
		}
		if (slot == null) {
			slot = allocator.getOrAllocate(key, discard);
			if (memo != null && slot != null) {
				memo.remember(allocator, slot);
			}
		}
		GuiItemBakingManager.afterLookup(plan, slot, state);
		this.gauntlet$lastSlot = slot;
		return slot;
	}

	/** Returns the slot's cached view instead of a new record on every HUD item draw (JFR: ~80 MB / 10 s). */
	@Redirect(
		method = "getOrUpdate",
		at = @At(value = "NEW", target = "net/minecraft/client/gui/render/GuiItemAtlas$SlotView"),
		require = 1
	)
	private GuiItemAtlas.SlotView gauntlet$reuseSlotView(
		@Coerce Object textureView, float u0, float v0, float u1, float v1
	) {
		DynamicAtlasAllocator.Slot slot = this.gauntlet$lastSlot;
		this.gauntlet$lastSlot = null;
		if (slot == null) {
			return gauntlet$newSlotView(textureView, u0, v0, u1, v1);
		}
		int perRow = this.slotTextureSize > 0 ? this.textureSize / this.slotTextureSize : 0;
		int index = slot.y() * perRow + slot.x();
		GuiItemAtlas.SlotView[] views = gauntlet$slotViews;
		if (views == null && perRow > 0) {
			views = gauntlet$slotViews = new GuiItemAtlas.SlotView[perRow * perRow];
		}
		if (views == null || slot.x() >= perRow || index < 0 || index >= views.length) {
			return gauntlet$newSlotView(textureView, u0, v0, u1, v1);
		}
		GuiItemAtlas.SlotView cached = views[index];
		if (cached != null && cached.textureView() == textureView
			&& cached.u0() == u0 && cached.v0() == v0 && cached.u1() == u1 && cached.v1() == v1) {
			return cached;
		}
		cached = gauntlet$newSlotView(textureView, u0, v0, u1, v1);
		views[index] = cached;
		return cached;
	}

	@Unique
	private static GuiItemAtlas.SlotView gauntlet$newSlotView(Object textureView, float u0, float v0, float u1, float v1) {
		try {
			return (GuiItemAtlas.SlotView) GAUNTLET$NEW_SLOT_VIEW.invokeExact(textureView, u0, v0, u1, v1);
		} catch (RuntimeException | Error e) {
			throw e;
		} catch (Throwable t) {
			throw new IllegalStateException(t);
		}
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void gauntlet$dropSlotViews(CallbackInfo ci) {
		this.gauntlet$lastSlot = null;
		this.gauntlet$currentItem = null;
		GuiItemAtlas.SlotView[] views = gauntlet$slotViews;
		if (views != null) {
			Arrays.fill(views, null);
			gauntlet$slotViews = null;
		}
	}

	@ModifyReturnValue(method = "getOrUpdate", at = @At("RETURN"))
	private GuiItemAtlas.SlotView gauntlet$recordSlotForRetainedGui(GuiItemAtlas.SlotView slotView) {
		GuiRetainedFrameCache.onAtlasSlotLookup(slotView);
		return slotView;
	}
}
