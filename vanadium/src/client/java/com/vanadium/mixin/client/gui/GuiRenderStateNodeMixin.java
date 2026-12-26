package com.vanadium.mixin.client.gui;

import com.vanadium.core.gui.GuiNodeBounds;
import com.vanadium.core.gui.IndexedRectList;
import com.vanadium.render.gui.GuiFeatures;
import com.vanadium.render.gui.GuiLayerIndex;
import com.vanadium.render.gui.GuiRenderStateNodeAccess;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.client.renderer.state.gui.ScreenArea;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Creates the lazily allocated per-layer lists that {@code GuiRenderState.hasIntersection} scans
 * (elements, items, text, picture-in-picture) as pooled {@link IndexedRectList}s, feeds bounds
 * directly on append without lambda dispatch, and exposes fast direct node traversal & intersection
 * via {@link GuiRenderStateNodeAccess}.
 */
@Mixin(GuiRenderState.Node.class)
abstract class GuiRenderStateNodeMixin implements GuiRenderStateNodeAccess {
	@Shadow @Final public GuiRenderState.Node parent;
	@Shadow public GuiRenderState.Node up;
	@Unique private final GuiNodeBounds vanadium$bounds = new GuiNodeBounds();

	@Shadow public List<GuiElementRenderState> elementStates;
	@Shadow public List<GuiElementRenderState> glyphStates;
	@Shadow public List<GuiItemRenderState> itemStates;
	@Shadow public List<GuiTextRenderState> textStates;
	@Shadow public List<PictureInPictureRenderState> picturesInPictureStates;

	@Unique private GuiLayerIndex vanadium$owner;

	@Override
	public void vanadium$bindLayerIndex(GuiLayerIndex index) {
		this.vanadium$owner = index;
	}

	@Override
	public void vanadium$resetNode() {
		up = null;
		elementStates = null;
		glyphStates = null;
		itemStates = null;
		textStates = null;
		picturesInPictureStates = null;
		vanadium$bounds.reset();
		vanadium$owner = null;
	}

	@SuppressWarnings("rawtypes")
	@Redirect(
		method = {"addItem", "addText", "addPicturesInPictureState", "addGuiElement"},
		at = @At(value = "NEW", target = "java/util/ArrayList")
	)
	private ArrayList vanadium$indexedLayerList() {
		if (vanadium$owner != null && GuiFeatures.get().layerIndexing) {
			var list = vanadium$owner.borrowList();
			list.track(vanadium$bounds);
			return list;
		}
		return new ArrayList<>();
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	@Redirect(
		method = {"addItem", "addText", "addPicturesInPictureState", "addGuiElement"},
		at = @At(value = "INVOKE", target = "Ljava/util/List;add(Ljava/lang/Object;)Z")
	)
	private boolean vanadium$addAreaDirect(List list, Object element) {
		if (list instanceof IndexedRectList indexed && element instanceof ScreenArea area) {
			ScreenRectangle bounds = area.bounds();
			if (bounds != null) {
				return indexed.addWithBounds(element, bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
			}
			return indexed.addNoBounds(element);
		}
		return list.add(element);
	}

	@SuppressWarnings("rawtypes")
	@Redirect(
		method = "addGlyph",
		at = @At(value = "NEW", target = "java/util/ArrayList")
	)
	private ArrayList vanadium$pooledGlyphList() {
		if (vanadium$owner != null && GuiFeatures.get().layerIndexing) {
			return vanadium$owner.borrowGlyphList();
		}
		return new ArrayList<>();
	}

	@Unique
	private static boolean vanadium$listIntersects(
		List<? extends ScreenArea> list, int left, int top, int right, int bottom, GuiLayerIndex fallbackIndex
	) {
		if (list instanceof IndexedRectList<?> indexed) {
			return indexed.intersectsAny(left, top, right, bottom);
		}
		return fallbackIndex.intersects(left, top, right, bottom, list);
	}

	@Override
	public boolean vanadium$intersectsNode(int left, int top, int right, int bottom, GuiLayerIndex fallbackIndex) {
		if (vanadium$bounds.excludes(left, top, right, bottom,
				elementStates, itemStates, textStates, picturesInPictureStates)) return false;
		List<GuiElementRenderState> elems = this.elementStates;
		if (elems != null && vanadium$listIntersects(elems, left, top, right, bottom, fallbackIndex)) {
			return true;
		}
		List<GuiItemRenderState> items = this.itemStates;
		if (items != null && vanadium$listIntersects(items, left, top, right, bottom, fallbackIndex)) {
			return true;
		}
		List<GuiTextRenderState> texts = this.textStates;
		if (texts != null && vanadium$listIntersects(texts, left, top, right, bottom, fallbackIndex)) {
			return true;
		}
		List<PictureInPictureRenderState> pips = this.picturesInPictureStates;
		return pips != null && vanadium$listIntersects(pips, left, top, right, bottom, fallbackIndex);
	}

	@Override public Object vanadium$up() { return up; }
	@Override public Object vanadium$parent() { return parent; }
	@Override public List<GuiElementRenderState> vanadium$elementStates() { return this.elementStates; }
	@Override public List<GuiElementRenderState> vanadium$glyphStates() { return this.glyphStates; }
	@Override public List<GuiItemRenderState> vanadium$itemStates() { return this.itemStates; }
	@Override public List<GuiTextRenderState> vanadium$textStates() { return this.textStates; }
	@Override public List<PictureInPictureRenderState> vanadium$picturesInPictureStates() { return this.picturesInPictureStates; }
}
