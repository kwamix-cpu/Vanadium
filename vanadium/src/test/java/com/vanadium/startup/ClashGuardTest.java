package com.vanadium.startup;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Ours stays, and only the handler that can't work beside it goes. */
class ClashGuardTest {
	private static final String M = "Lorg/spongepowered/asm/mixin/";
	private final List<String> log = new ArrayList<>();

	private static AnnotationNode note(String desc, Object... values) {
		AnnotationNode a = new AnnotationNode(desc);
		a.values = new ArrayList<>(List.of(values));
		return a;
	}

	private static AnnotationNode at(String point, Object... more) {
		AnnotationNode a = note(M + "injection/At;", "value", point);
		a.values.addAll(List.of(more));
		return a;
	}

	private static AnnotationNode inject(String method, String point) {
		return note(M + "injection/Inject;", "method", List.of(method), "at", List.of(at(point)));
	}

	private static MethodNode method(String name, AnnotationNode note) {
		MethodNode m = new MethodNode(Opcodes.ACC_PRIVATE, name, "()V", null, null);
		if (note != null) m.visibleAnnotations = new ArrayList<>(List.of(note));
		return m;
	}

	private static ClassNode node(MethodNode... methods) {
		ClassNode c = new ClassNode();
		c.name = "game/Renderer";
		c.methods.addAll(List.of(methods));
		return c;
	}

	private void settle(ClashGuard.Part... parts) {
		ClashGuard.settle(node(method("draw", null), method("other", null)), List.of(parts), log::add);
	}

	private static ClashGuard.Part ours(int priority, MethodNode... m) { return new ClashGuard.Part("com.vanadium.mixin.client.OurMixin", priority, node(m)); }
	private static ClashGuard.Part theirs(MethodNode... m) { return new ClashGuard.Part("some.mod.TheirMixin", 1000, node(m)); }

	private static Object require(AnnotationNode a) {
		int i = a.values.indexOf("require");
		return i < 0 ? null : a.values.get(i + 1);
	}

	@Test void theirHandlerStaysInOurMethodWithoutHavingToFindItsPlace() {
		AnnotationNode a = inject("draw()V", "INVOKE"), elsewhere = inject("other", "INVOKE");
		ClashGuard.Part their = theirs(method("radius", a), method("free", elsewhere));
		settle(ours(500, method("draw", note(M + "Overwrite;"))), their);
		assertEquals(2, their.node().methods.size());
		assertEquals(0, require(a));
		assertNull(require(elsewhere));
		assertEquals(List.of(), log);
	}

	@Test void theirHandlerThatMixinWouldRefuseIsLeftOut() {
		ClashGuard.Part their = theirs(method("radius", inject("draw", "INVOKE")), method("start", inject("draw", "HEAD")));
		settle(ours(1000, method("draw", note(M + "Overwrite;"))), their);
		assertEquals("start", their.node().methods.getFirst().name);
		assertEquals(1, their.node().methods.size());
		assertEquals(1, log.size());
	}

	@Test void ourMethodWinsOverTheirs() {
		ClashGuard.Part our = ours(500, method("draw", note(M + "Overwrite;")));
		ClashGuard.Part their = theirs(method("draw", note(M + "Overwrite;")), method("other", note(M + "Overwrite;")));
		settle(our, their);
		assertEquals(1, our.node().methods.size());
		assertEquals("other", their.node().methods.getFirst().name);
		assertEquals(1, their.node().methods.size());
	}

	@Test void ourHandlerDoesNotCloseTheGameOverTheirMethod() {
		AnnotationNode start = inject("draw", "HEAD");
		ClashGuard.Part our = ours(1000, method("a", start), method("b", inject("draw", "INVOKE")));
		ClashGuard.Part their = theirs(method("draw", note(M + "Overwrite;")));
		settle(our, their);
		assertEquals(1, our.node().methods.size());
		assertEquals(0, require(start));
		assertEquals(1, their.node().methods.size());
	}

	@Test void oneRedirectOfACallIsLeft() {
		AnnotationNode mine = note(M + "injection/Redirect;", "method", List.of("draw"), "at", at("INVOKE", "target", "La;b()V"));
		AnnotationNode same = note(M + "injection/Redirect;", "method", List.of("draw()V"), "at", at("INVOKE", "target", "La;b()V"));
		AnnotationNode another = note(M + "injection/Redirect;", "method", List.of("draw"), "at", at("INVOKE", "target", "La;c()V"));
		ClashGuard.Part their = theirs(method("x", same), method("y", another));
		settle(ours(500, method("m", mine)), their);
		assertEquals(1, their.node().methods.size());
		assertEquals("y", their.node().methods.getFirst().name);
		assertNull(require(another));
		assertEquals(0, require(mine));
	}
}
