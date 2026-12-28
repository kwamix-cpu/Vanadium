package com.vanadium.ui;

import com.vanadium.VanadiumClient;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.HashMap;
import java.util.Map;

/** One immutable snapshot for all settings painters. The in-world HUD has its own fixed colors. */
final class VideoPalette {
	static final VideoPalette DEFAULT = new VideoPalette(Map.of());
	static VideoPalette colors = DEFAULT;

	final int window, panel, raised, hover, sunken, border, text, secondary, muted;
	final int marker, ink, action, actionHover, onAction, selection, selectionBorder, track, thumb;
	final int card, divider, fieldBorder, backdrop, scroll, tick;
	/** The far end of the gradients, a switch or track that is off, and the outlines of buttons and fields. */
	final int marker2, off, outline, outlineHot, field, fieldHover, side;

	VideoPalette(Map<String, Integer> roles) {
		panel = roles.getOrDefault("MATERIAL_PANEL", 0xff151e2a);
		window = roles.getOrDefault("WINDOW_FILL", roles.isEmpty() ? 0xb80c1219 : alpha(panel, 0xe0));
		raised = roles.getOrDefault("MATERIAL_RAISED", 0x30bfd6f5);
		hover = roles.getOrDefault("MATERIAL_HOVER", 0x48bfd6f5);
		sunken = roles.getOrDefault("MATERIAL_SUNKEN", 0xff0f1620);
		border = roles.getOrDefault("MATERIAL_BORDER_STRONG", 0x2effffff);
		text = roles.getOrDefault("MATERIAL_TEXT", 0xffe9eef6);
		secondary = roles.getOrDefault("MATERIAL_TEXT_SECONDARY", 0xffaeb8c8);
		muted = roles.getOrDefault("MATERIAL_TEXT_MUTED", 0xff7c889b);
		marker = roles.getOrDefault("ACCENT_MARKER", 0xff22c3e6);
		action = roles.getOrDefault("ACTION_STRONG", marker);
		actionHover = roles.getOrDefault("ACTION_HOVER", UiTheme.lerpColor(action, 0xffffffff, .18));
		onAction = roles.getOrDefault("ON_ACTION", 0xffffffff);
		ink = roles.getOrDefault("inspectorInk", roles.isEmpty() ? UiTheme.lerpColor(marker, 0xffffffff, .4) : marker);
		selection = roles.getOrDefault("inspectorSelection", alpha(marker, 0x2c));
		selectionBorder = roles.getOrDefault("inspectorSelectionBorder", alpha(ink, 0x36));
		track = roles.getOrDefault("inspectorTrack", 0xff2b3747);
		thumb = roles.getOrDefault("inspectorThumb", onAction);
		marker2 = roles.isEmpty() ? 0xff8b5cf6 : action;
		off = track;
		outline = alpha(text, 0x17);
		outlineHot = alpha(text, 0x2e);
		field = roles.isEmpty() ? 0x18bfd6f5 : alpha(text, 0x10);
		fieldHover = roles.isEmpty() ? 0x28bfd6f5 : alpha(text, 0x20);
		side = 0x22000000;
		card = alpha(text, 0x10);
		divider = alpha(text, 0x1a);
		fieldBorder = alpha(text, 0x17);
		backdrop = alpha(roles.getOrDefault("MATERIAL_CANVAS", 0xff000000), roles.isEmpty() ? 0x73 : 0x44);
		scroll = roles.isEmpty() ? marker : alpha(text, 0x70);
		tick = UiTheme.lerpColor(track, 0xffffffff, .22);
	}

	private static int alpha(int rgb, int alpha) {
		return (rgb & 0xffffff) | alpha << 24;
	}

	/** Bound only when Aurora is installed. A profile switch replaces the resolved theme object. */
	private static final class Aurora {
		private final MethodHandle current;
		private final MethodHandle color;
		private final Class<?> token, surface;
		private Object previous;

		private Aurora() throws ReflectiveOperationException {
			Class<?> manager = Class.forName("com.aurora.client.theme.ThemeManager");
			token = Class.forName("com.aurora.client.theme.ThemeToken");
			surface = Class.forName("com.aurora.client.ui.component.MaterialSurface");
			var lookup = MethodHandles.publicLookup();
			current = lookup.unreflect(manager.getMethod("current")).asType(MethodType.methodType(Object.class));
			color = lookup.unreflect(manager.getMethod("color", token));
		}

		static Aurora connect() {
			if (!FabricLoader.getInstance().isModLoaded("aurora")) return null;
			try {
				return new Aurora();
			} catch (ReflectiveOperationException | LinkageError e) {
				VanadiumClient.LOGGER.debug("Aurora theme API unavailable", e);
				return null;
			}
		}

		VideoPalette read() throws Throwable {
			Object theme = current.invokeExact();
			if (theme == previous) return colors;
			Map<String, Integer> roles = new HashMap<>();
			for (Object key : token.getEnumConstants()) {
				roles.put(((Enum<?>) key).name(), (int) color.invoke(key));
			}
			for (String name : new String[]{"inspectorInk", "inspectorSelection", "inspectorSelectionBorder",
					"inspectorTrack", "inspectorThumb"}) {
				try {
					roles.put(name, (int) surface.getMethod(name).invoke(null));
				} catch (NoSuchMethodException ignored) {
					// Older Aurora versions expose the base palette only.
				}
			}
			previous = theme;
			return new VideoPalette(roles);
		}
	}

	private static final class Bridge {
		static Aurora aurora = Aurora.connect();
	}

	static boolean refresh() {
		if (Bridge.aurora == null) return false;
		VideoPalette before = colors;
		try {
			colors = Bridge.aurora.read();
		} catch (Throwable failure) {
			if (failure instanceof VirtualMachineError fatal) throw fatal;
			VanadiumClient.LOGGER.debug("Falling back to the standalone settings theme", failure);
			Bridge.aurora = null;
			colors = DEFAULT;
		}
		return colors != before;
	}
}
