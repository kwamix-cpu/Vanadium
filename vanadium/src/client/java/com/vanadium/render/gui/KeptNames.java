package com.vanadium.render.gui;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;

/**
 * Name tags, measured and laid out once. Entities build a new {@link Component} for their name every
 * frame, so names are found by what they say. Taken from Vantix and fitted to {@link KeptText}.
 * Render thread only.
 */
public final class KeptNames {
	/** A name is laid out again after this long, in case a glyph or a translation changed. */
	private static final long OLD_NS = 2_000_000_000L;
	private static final long UNUSED_NS = 1_000_000_000L;
	private static final int MOST = 4096;
	/** An entity's name is asked for again after this long, about one tick. */
	private static final long ASK_NS = 50_000_000L;

	/** What is known about a component, kept on the component itself, so that reading it touches little memory. */
	public interface Holder {
		@Nullable Known vanadium$known();
		void vanadium$known(@Nullable Known known);
	}

	/** On entities: the name they show. */
	public interface Named {
		@Nullable Known vanadium$name();
		void vanadium$name(@Nullable Known name);
	}

	/** A component and what shows whether somebody changed it since. */
	public static final class Known {
		private final Component text;
		private final Style style;
		private final int siblings;
		private final long made = now;
		private long asked = now;
		private @Nullable Name name;
		private long turned = now - ASK_NS;
		private boolean upsideDown;

		private Known(Component text) {
			this.text = text;
			this.style = text.getStyle();
			this.siblings = text.getSiblings().size();
		}

		private boolean unchanged() {
			return text.getStyle() == style && text.getSiblings().size() == siblings;
		}
	}

	/** Shared by all components that say the same. */
	private static final class Name {
		private final Font font;
		private final long made = now;
		private final long generation = KeptNames.generation;
		private long used;
		private int width = -1;
		private @Nullable FormattedCharSequence order;
		private boolean changing;
		private final List<Placed> placed = new ArrayList<>(2);

		private Name(Font font) {
			this.font = font;
		}
	}

	private record Placed(float x, float y, int color, int background, KeptText text) {}

	private static final Map<Component, Name> NAMES = new HashMap<>();
	private static long now;
	private static long swept;
	private static long generation;

	private KeptNames() {}

	public static void beginFrame() {
		now = System.nanoTime();
		if (NAMES.isEmpty() || now - swept < UNUSED_NS && NAMES.size() <= MOST) return;
		swept = now;
		if (NAMES.size() > MOST) NAMES.clear();
		else NAMES.values().removeIf(name -> now - name.used > UNUSED_NS);
	}

	/** The name an entity shows. The game builds a new one every frame, with a hover text nobody can see. */
	public static @Nullable Component displayName(Entity entity, Operation<Component> ask) {
		if (!(entity instanceof Named named) || !GuiFeatures.get().fastLtrText) return ask.call(entity);
		Known last = named.vanadium$name();
		if (last != null && now - last.asked < ASK_NS && last.unchanged()) return last.text;
		Component text = ask.call(entity);
		if (last != null && last.text.equals(text) && last.unchanged()) {
			last.asked = now;
			return last.text;
		}
		named.vanadium$name(text == null ? null : new Known(text));
		return text;
	}

	/**
	 * Whether this entity hangs upside down because of its name. The game puts the name of every mob
	 * together for that in every frame. Null when it must be asked, and {@link #upsideDown(Entity, boolean)}
	 * takes the answer.
	 */
	public static @Nullable Boolean upsideDown(Entity entity) {
		Known name = entity instanceof Named named ? named.vanadium$name() : null;
		return name != null && now - name.turned < ASK_NS ? name.upsideDown : null;
	}

	public static void upsideDown(Entity entity, boolean answer) {
		Known name = entity instanceof Named named ? named.vanadium$name() : null;
		if (name == null) return;
		name.upsideDown = answer;
		name.turned = now;
	}

	private static Known known(Component text) {
		Known known = text instanceof Holder holder ? holder.vanadium$known() : null;
		if (known == null || now - known.made > OLD_NS || !known.unchanged()) {
			known = new Known(text);
			if (text instanceof Holder holder) holder.vanadium$known(known);
		}
		return known;
	}

	private static Name name(Font font, Component text) {
		if (generation != WorldPreparedTextCache.generation()) {
			generation = WorldPreparedTextCache.generation();
			NAMES.clear();
		}
		Known known = known(text);
		Name name = known.name;
		if (name == null || name.font != font || now - name.made > OLD_NS || name.generation != generation) {
			name = NAMES.get(text);
			if (name == null || now - name.made > OLD_NS || name.font != font) {
				name = new Name(font);
				// The key must stay what it says now, even if its owner changes it later.
				NAMES.remove(text);
				NAMES.put(text.copy(), name);
			}
			known.name = name;
		}
		name.used = now;
		return name;
	}

	public static int width(Font font, Component text) {
		if (!GuiFeatures.get().fastLtrText) return font.width(text);
		Name name = name(font, text);
		if (name.width < 0) name.width = font.width(text);
		return name.width;
	}

	/** Null when the game must lay this name out itself. */
	public static Font.@Nullable PreparedText prepare(Font font, Component text, float x, float y, int color, int background,
			Font.DisplayMode mode) {
		if (!GuiFeatures.get().fastLtrText) return null;
		Name name = name(font, text);
		if (name.changing) return null;
		List<Placed> placed = name.placed;
		for (int i = 0, n = placed.size(); i < n; i++) {
			Placed p = placed.get(i);
			if (p.x == x && p.y == y && p.color == color && p.background == background && p.text.fits(mode)) return p.text;
		}
		if (name.order == null) name.order = text.getVisualOrderText();
		Font.PreparedText built = font.prepareText(name.order, x, y, color, false, false, background);
		if (WorldPreparedTextCache.isDeferred()) return built;
		KeptText kept = KeptText.of(name.order, built, mode, placed.isEmpty() ? null : placed.getFirst().text);
		if (kept == null) {
			name.changing = true;
			return built;
		}
		if (placed.size() >= 8) placed.clear();
		placed.add(new Placed(x, y, color, background, kept));
		return kept;
	}
}
