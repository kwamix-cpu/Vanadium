package com.vanadium.startup;

import com.llamalad7.mixinextras.utils.MixinInternals;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.ext.IExtension;
import org.spongepowered.asm.mixin.transformer.ext.ITargetClassContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Settles clashes between Vanadium's or Vantage's mixins and other mods' before Mixin applies them. A handler that finds
 * nothing to attach to normally closes the game or leaves the class half changed. Here ours stays, and only the single
 * handler that can't work beside it goes. The rest of the other mod keeps working.
 *
 * <ul>
 *   <li>Another mod overwrites or injects into a method that we overwrite: our method stays. Its handler attaches to our
 *       method where it can (our overwriting mixins have a low priority for that) and is left out where it can't.</li>
 *   <li>Another mod redirects the same call as we do: our redirect stays.</li>
 *   <li>Another mod overwrites a method that we inject into: its method stays, since the game would miss it, and our
 *       handler attaches where it can.</li>
 * </ul>
 */
public final class ClashGuard implements IExtension {
	private static final Logger LOGGER = LoggerFactory.getLogger("Vanadium");
	private static final String MIXIN = "Lorg/spongepowered/asm/mixin/";
	private static final String OVERWRITE = MIXIN + "Overwrite;";
	private static final String REDIRECT = MIXIN + "injection/Redirect;";
	private static final String LOCAL_CAPTURE = MIXIN + "injection/callback/LocalCapture;";
	private static final String LOCAL = "Lcom/llamalad7/mixinextras/sugar/Local;";
	/** Mixin allows these points in an overwritten method whatever the priorities are. */
	private static final Set<String> ALWAYS_ALLOWED = Set.of("HEAD", "RETURN", "TAIL");
	private static boolean registered;

	/** One mixin that is about to be applied to a class. */
	public record Part(String mixin, int priority, ClassNode node) {
		boolean ours() {
			return mixin.startsWith("com.vanadium.mixin.") || mixin.startsWith("vantage.mixin.");
		}
	}

	public static synchronized void register() {
		if (registered) return;
		registered = true;
		try {
			MixinInternals.registerExtension(new ClashGuard(), true);
		} catch (Throwable t) {
			// Another MixinExtras, or no mixin environment (unit tests): Mixin reports clashes itself then.
			LOGGER.debug("Clashes with other mods can't be settled here", t);
		}
	}

	@Override
	public boolean checkActive(MixinEnvironment environment) {
		return true;
	}

	@Override
	public void preApply(ITargetClassContext context) {
		try {
			List<Part> parts = new ArrayList<>();
			boolean ours = false;
			boolean theirs = false;
			for (var pair : MixinInternals.getMixinsFor(context)) {
				Part part = new Part(pair.getLeft().getClassName(), pair.getLeft().getPriority(), pair.getRight());
				parts.add(part);
				if (part.ours()) ours = true;
				else theirs = true;
			}
			if (ours && theirs) settle(context.getClassNode(), parts, LOGGER::info);
		} catch (Throwable t) {
			LOGGER.warn("Couldn't look for clashes with other mods", t);
		}
	}

	@Override
	public void postApply(ITargetClassContext context) {}

	@Override
	public void export(MixinEnvironment env, String name, boolean force, ClassNode classNode) {}

	/** Changes the mixins' own classes, which Mixin reads next. */
	public static void settle(ClassNode target, List<Part> parts, Consumer<String> log) {
		Map<String, Part> ourBodies = new HashMap<>();
		Map<String, Part> theirBodies = new HashMap<>();
		for (Part part : parts) {
			for (MethodNode m : part.node.methods) {
				if (annotation(m, OVERWRITE) != null) (part.ours() ? ourBodies : theirBodies).putIfAbsent(m.name + m.desc, part);
			}
		}
		for (Part part : parts) {
			if (part.ours() && !theirBodies.isEmpty()) keepOurs(target, part, theirBodies, log);
			if (!part.ours() && !ourBodies.isEmpty()) fitTheirs(target, part, ourBodies, log);
		}
		redirects(target, parts, log);
	}

	private static void fitTheirs(ClassNode target, Part part, Map<String, Part> ourBodies, Consumer<String> log) {
		part.node.methods.removeIf(m -> {
			Part owner = annotation(m, OVERWRITE) == null ? null : ourBodies.get(m.name + m.desc);
			if (owner != null) {
				log.accept(line(part, m, target) + " is left out: " + simple(owner.mixin) + " replaces the same method");
				return true;
			}
			AnnotationNode handler = handler(m);
			if (handler == null) return false;
			for (MethodNode t : targets(target, handler)) {
				Part body = ourBodies.get(t.name + t.desc);
				if (body == null) continue;
				if (refused(handler, part, body) || takesLocals(m)) {
					log.accept(line(part, m, target) + " is left out: it can't attach to " + simple(body.mixin) + "'s " + t.name);
					return true;
				}
				relax(handler);
			}
			return false;
		});
	}

	private static void keepOurs(ClassNode target, Part part, Map<String, Part> theirBodies, Consumer<String> log) {
		part.node.methods.removeIf(m -> {
			AnnotationNode handler = handler(m);
			if (handler == null) return false;
			for (MethodNode t : targets(target, handler)) {
				Part body = theirBodies.get(t.name + t.desc);
				if (body == null) continue;
				if (refused(handler, part, body)) {
					log.accept(line(part, m, target) + " is left out: " + body.mixin + " replaced " + t.name);
					return true;
				}
				relax(handler);
			}
			return false;
		});
	}

	/** Two redirects of one call: Mixin keeps the one with the higher priority and closes the game over the other. */
	private static void redirects(ClassNode target, List<Part> parts, Consumer<String> log) {
		for (Part our : parts) {
			if (!our.ours()) continue;
			for (MethodNode ourMethod : our.node.methods) {
				AnnotationNode mine = annotation(ourMethod, REDIRECT);
				if (mine == null) continue;
				List<MethodNode> places = targets(target, mine);
				for (Part their : parts) {
					if (their.ours()) continue;
					their.node.methods.removeIf(m -> {
						AnnotationNode other = annotation(m, REDIRECT);
						if (other == null || !sameCall(mine, other)) return false;
						List<MethodNode> all = targets(target, other);
						List<MethodNode> shared = new ArrayList<>(all);
						shared.retainAll(places);
						if (shared.isEmpty()) return false;
						relax(mine);
						relax(other);
						boolean covered = shared.size() == all.size() && Objects.equals(at(mine, "ordinal"), at(other, "ordinal"));
						if (their.priority <= our.priority || !covered) return false;
						log.accept(line(their, m, target) + " is left out: " + simple(our.mixin) + " changes the same call");
						return true;
					});
				}
			}
		}
	}

	private static boolean sameCall(AnnotationNode a, AnnotationNode b) {
		Object x = at(a, "target");
		Object y = at(b, "target");
		return x != null && y != null && x.toString().replace(" ", "").equals(y.toString().replace(" ", ""));
	}

	private static Object at(AnnotationNode handler, String key) {
		return value(handler, "at") instanceof AnnotationNode at ? value(at, key) : null;
	}

	/** Mixin lets a handler into an overwritten method only with a higher priority, except at its start and its returns. */
	private static boolean refused(AnnotationNode handler, Part part, Part body) {
		if (part.priority > body.priority) return false;
		Object at = value(handler, "at");
		if (at == null) return handler.desc.endsWith("/ModifyConstant;");
		for (Object o : at instanceof List<?> l ? l : List.of(at)) {
			Object point = o instanceof AnnotationNode a ? value(a, "value") : null;
			if (point == null || !ALWAYS_ALLOWED.contains(point.toString())) return true;
		}
		return false;
	}

	/** Nothing to attach to is fine from now on, and so are other locals than it expects. */
	private static void relax(AnnotationNode handler) {
		put(handler, "require", 0);
		put(handler, "expect", 0);
		if (value(handler, "locals") instanceof String[] capture && capture[1].startsWith("CAPTURE_FAIL")) {
			put(handler, "locals", new String[]{LOCAL_CAPTURE, "CAPTURE_FAILSOFT"});
		}
	}

	/** Takes variables of the method with {@code @Local}. Ours has others, and a missing one always fails. */
	private static boolean takesLocals(MethodNode m) {
		for (List<AnnotationNode>[] all : Arrays.asList(m.visibleParameterAnnotations, m.invisibleParameterAnnotations)) {
			if (all == null) continue;
			for (List<AnnotationNode> one : all) {
				if (one == null) continue;
				for (AnnotationNode a : one) if (a.desc.equals(LOCAL) && !Boolean.TRUE.equals(value(a, "argsOnly"))) return true;
			}
		}
		return false;
	}

	/** The methods of the class that an injector's {@code method} names. */
	private static List<MethodNode> targets(ClassNode target, AnnotationNode handler) {
		List<MethodNode> out = new ArrayList<>();
		if (!(value(handler, "method") instanceof List<?> selectors)) return out;
		for (Object o : selectors) {
			String s = o.toString().replace(" ", "");
			int desc = s.indexOf('(');
			String name = desc < 0 ? s : s.substring(0, desc);
			name = name.substring(Math.max(name.lastIndexOf(';'), name.lastIndexOf('.')) + 1);
			boolean any = name.endsWith("*");
			if (any) name = name.substring(0, name.length() - 1);
			for (MethodNode m : target.methods) {
				boolean named = any ? m.name.startsWith(name) : m.name.equals(name);
				if (named && (desc < 0 || m.desc.equals(s.substring(desc))) && !out.contains(m)) out.add(m);
			}
		}
		return out;
	}

	/** The injector annotation of a method: it names the methods it goes into. */
	private static AnnotationNode handler(MethodNode m) {
		for (List<AnnotationNode> all : Arrays.asList(m.visibleAnnotations, m.invisibleAnnotations)) {
			if (all != null) for (AnnotationNode a : all) if (value(a, "method") instanceof List<?>) return a;
		}
		return null;
	}

	private static AnnotationNode annotation(MethodNode m, String desc) {
		for (List<AnnotationNode> all : Arrays.asList(m.visibleAnnotations, m.invisibleAnnotations)) {
			if (all != null) for (AnnotationNode a : all) if (a.desc.equals(desc)) return a;
		}
		return null;
	}

	private static Object value(AnnotationNode a, String key) {
		if (a.values == null) return null;
		for (int i = 0; i + 1 < a.values.size(); i += 2) if (key.equals(a.values.get(i))) return a.values.get(i + 1);
		return null;
	}

	private static void put(AnnotationNode a, String key, Object value) {
		if (a.values == null) a.values = new ArrayList<>();
		for (int i = 0; i + 1 < a.values.size(); i += 2) {
			if (key.equals(a.values.get(i))) {
				a.values.set(i + 1, value);
				return;
			}
		}
		a.values.add(key);
		a.values.add(value);
	}

	private static String simple(String name) {
		return name.substring(name.lastIndexOf('.') + 1);
	}

	private static String line(Part part, MethodNode m, ClassNode target) {
		return part.mixin + "." + m.name + " (" + simple(target.name.replace('/', '.')) + ")";
	}
}
