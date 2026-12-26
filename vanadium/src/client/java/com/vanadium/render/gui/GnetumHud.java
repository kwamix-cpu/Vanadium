package com.vanadium.render.gui;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Gnetum paints the HUD into its own picture over several frames and then rests until the next one is
 * due. While it rests every frame shows the same picture, so {@link HudPacer} may skip those frames.
 * While it paints, each frame must run.
 */
final class GnetumHud {
	private static final boolean THERE = FabricLoader.getInstance().isModLoaded("gnetum");
	private static final Handles HANDLES = THERE ? Handles.find() : null;
	private static boolean failed;

	private record Handles(MethodHandle pass, MethodHandle config, MethodHandle enabled, MethodHandle counter,
			MethodHandle belowMax, MethodHandle framebuffers, MethodHandle needsCatchUp) {
		static Handles find() {
			try {
				MethodHandles.Lookup lookup = MethodHandles.publicLookup();
				Class<?> gnetum = Class.forName("me.decce.gnetum.Gnetum");
				Class<?> config = Class.forName("me.decce.gnetum.GnetumConfig");
				Class<?> counter = Class.forName("me.decce.gnetum.FpsCounter");
				Class<?> framebuffers = Class.forName("me.decce.gnetum.Framebuffers");
				MethodType yesNo = MethodType.methodType(boolean.class);
				MethodType ask = MethodType.methodType(boolean.class, Object.class);
				MethodType get = MethodType.methodType(Object.class);
				return new Handles(
					lookup.findStaticGetter(gnetum, "pass", int.class),
					lookup.findStaticGetter(gnetum, "config", config).asType(get),
					lookup.findVirtual(config, "isEnabled", yesNo).asType(ask),
					lookup.findStaticGetter(gnetum, "FPS_COUNTER", counter).asType(get),
					lookup.findVirtual(counter, "belowMax", yesNo).asType(ask),
					lookup.findStatic(gnetum, "framebuffers", MethodType.methodType(framebuffers)).asType(get),
					lookup.findVirtual(framebuffers, "needsCatchUp", yesNo).asType(ask));
			} catch (ReflectiveOperationException | LinkageError e) {
				return null;
			}
		}
	}

	private GnetumHud() {}

	/** Whether Gnetum paints the HUD now. It can be turned off in its settings, and turns itself off. */
	static boolean active() {
		Handles h = HANDLES;
		if (h == null || failed) return THERE;
		try {
			return (boolean) h.enabled.invokeExact((Object) h.config.invokeExact());
		} catch (Throwable t) {
			failed = true;
			return true;
		}
	}

	/** Whether this frame would show the same HUD as the last one. An unknown Gnetum is never skipped. */
	static boolean resting() {
		if (!THERE) return true;
		Handles h = HANDLES;
		if (h == null || failed) return false;
		if (!active()) return true;
		try {
			return (int) h.pass.invokeExact() == 0
				&& !(boolean) h.belowMax.invokeExact((Object) h.counter.invokeExact())
				&& !(boolean) h.needsCatchUp.invokeExact((Object) h.framebuffers.invokeExact());
		} catch (Throwable t) {
			failed = true;
			return false;
		}
	}
}
