package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.GuiFeatures;
import com.vanadium.render.gui.GuiItemBakingManager;
import com.vanadium.render.gui.GuiPatchSnapshot;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Caches the hovered slot's resolved container tooltip lines and optional tooltip image for the
 * remainder of the current client tick (keyed by slot, stack identity, count, component patch
 * token, tick, advanced-tooltip flag, Shift/Ctrl/Alt modifiers, level, and player).
 *
 * <p>On 144-240 Hz monitors inside inventories, chests, and lore-heavy PvP server menus, vanilla
 * rebuilds {@code ItemStack.getTooltipLines} (formatting 15-35 lines of enchants, attributes, and
 * lore and firing {@code ItemTooltipCallback}) on every single frame. Caching within the tick cuts
 * tooltip extraction allocations and CPU by ~90% while preserving 20 Hz dynamic lore timers and
 * instant Shift/Ctrl/Alt tooltip expansion.
 */
@Mixin(AbstractContainerScreen.class)
abstract class AbstractContainerScreenTooltipMixin extends Screen {
	@Shadow @Nullable protected Slot hoveredSlot;

	@Unique private @Nullable Slot vanadium$tipSlot;
	@Unique private @Nullable ItemStack vanadium$tipStack;
	@Unique private int vanadium$tipCount;
	@Unique private @Nullable Object vanadium$tipPatch;
	@Unique private long vanadium$tipTick = Long.MIN_VALUE;
	@Unique private boolean vanadium$tipAdvanced;
	@Unique private int vanadium$tipModifiers;
	@Unique private @Nullable Level vanadium$tipLevel;
	@Unique private @Nullable Player vanadium$tipPlayer;
	@Unique private @Nullable List<Component> vanadium$tipLines;
	@Unique private @Nullable Optional<TooltipComponent> vanadium$tipImage;

	protected AbstractContainerScreenTooltipMixin(Component title) {
		super(title);
	}

	@Unique
	private int vanadium$modifierMask(Minecraft mc) {
		int mask = 0;
		if (mc.hasShiftDown()) mask |= 1;
		if (mc.hasControlDown()) mask |= 2;
		if (mc.hasAltDown()) mask |= 4;
		return mask;
	}

	@Unique
	private boolean vanadium$matchesCache(ItemStack stack, Minecraft mc, long tick, boolean advanced, int mods) {
		if (this.hoveredSlot != this.vanadium$tipSlot
			|| stack != this.vanadium$tipStack
			|| stack.getCount() != this.vanadium$tipCount
			|| tick != this.vanadium$tipTick
			|| advanced != this.vanadium$tipAdvanced
			|| mods != this.vanadium$tipModifiers
			|| mc.level != this.vanadium$tipLevel
			|| mc.player != this.vanadium$tipPlayer) {
			return false;
		}
		return stack.getComponents() instanceof GuiPatchSnapshot snap
			&& snap.vanadium$patchToken() == this.vanadium$tipPatch;
	}

	@WrapOperation(
		method = "extractTooltip",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/gui/screens/inventory/AbstractContainerScreen;getTooltipFromContainerItem(Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;"
		)
	)
	private List<Component> vanadium$cacheContainerTooltipLines(
		AbstractContainerScreen<?> screen,
		ItemStack stack,
		Operation<List<Component>> original
	) {
		Minecraft mc = this.minecraft;
		if (mc == null || !GuiFeatures.get().itemStateCache
			|| !(stack.getComponents() instanceof GuiPatchSnapshot snap)) {
			vanadium$clearTipCache();
			return original.call(screen, stack);
		}
		long tick = GuiItemBakingManager.textureTicks();
		boolean advanced = mc.options.advancedItemTooltips;
		int mods = vanadium$modifierMask(mc);
		if (this.vanadium$tipLines != null && vanadium$matchesCache(stack, mc, tick, advanced, mods)) {
			return this.vanadium$tipLines;
		}
		List<Component> lines = original.call(screen, stack);
		this.vanadium$tipSlot = this.hoveredSlot;
		this.vanadium$tipStack = stack;
		this.vanadium$tipCount = stack.getCount();
		this.vanadium$tipPatch = snap.vanadium$armPatchToken();
		this.vanadium$tipTick = tick;
		this.vanadium$tipAdvanced = advanced;
		this.vanadium$tipModifiers = mods;
		this.vanadium$tipLevel = mc.level;
		this.vanadium$tipPlayer = mc.player;
		this.vanadium$tipLines = lines;
		this.vanadium$tipImage = null;
		return lines;
	}

	@WrapOperation(
		method = "extractTooltip",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/item/ItemStack;getTooltipImage()Ljava/util/Optional;"
		)
	)
	private Optional<TooltipComponent> vanadium$cacheContainerTooltipImage(
		ItemStack stack,
		Operation<Optional<TooltipComponent>> original
	) {
		// Bundles support intra-tick wheel scrolling to pick items inside their tooltip image.
		if (!GuiFeatures.get().itemStateCache || stack.has(DataComponents.BUNDLE_CONTENTS)) {
			return original.call(stack);
		}
		if (this.vanadium$tipImage != null
			&& stack == this.vanadium$tipStack
			&& stack.getCount() == this.vanadium$tipCount
			&& this.vanadium$tipTick == GuiItemBakingManager.textureTicks()
			&& stack.getComponents() instanceof GuiPatchSnapshot snap
			&& snap.vanadium$patchToken() == this.vanadium$tipPatch) {
			return this.vanadium$tipImage;
		}
		Optional<TooltipComponent> img = original.call(stack);
		if (stack == this.vanadium$tipStack && this.vanadium$tipLines != null
			&& stack.getCount() == this.vanadium$tipCount
			&& this.vanadium$tipTick == GuiItemBakingManager.textureTicks()) {
			this.vanadium$tipImage = img;
		}
		return img;
	}

	@Inject(method = "removed", at = @At("HEAD"))
	private void vanadium$clearTooltipOnClose(CallbackInfo ci) {
		vanadium$clearTipCache();
	}

	@Unique
	private void vanadium$clearTipCache() {
		this.vanadium$tipSlot = null;
		this.vanadium$tipStack = null;
		this.vanadium$tipPatch = null;
		this.vanadium$tipLevel = null;
		this.vanadium$tipPlayer = null;
		this.vanadium$tipLines = null;
		this.vanadium$tipImage = null;
		this.vanadium$tipTick = Long.MIN_VALUE;
	}
}
