package com.vanadium.render.gui;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.vanadium.core.config.VanadiumConfig;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Interaction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KeptNamesTest {
	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	private int asked;
	private final Operation<Component> ask = args -> {
		asked++;
		return Component.literal("Sheep");
	};

	/** Without its mixin an entity has no room for a name. */
	private static class Sheep extends Interaction implements KeptNames.Named {
		private KeptNames.Known name;

		private Sheep() {
			super(null, null);
		}

		@Override public KeptNames.Known vanadium$name() { return name; }
		@Override public void vanadium$name(KeptNames.Known name) { this.name = name; }
	}

	private static Entity entity() throws Exception {
		var unsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
		unsafe.setAccessible(true);
		return (Entity) ((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(Sheep.class);
	}

	@Test
	void anEntityIsAskedForItsNameOnceUntilTheNameChanges() throws Exception {
		VanadiumConfig config = new VanadiumConfig();
		config.guiFastLtrText = true;
		GuiFeatures.init(config);
		KeptNames.beginFrame();
		Entity sheep = entity();
		Component first = KeptNames.displayName(sheep, ask);
		assertSame(first, KeptNames.displayName(sheep, ask));
		assertEquals(1, asked);
		// Another mod adds its own part to the name it was given. The next frame must start without it.
		first.getSiblings().add(Component.literal(" 20 ms"));
		Component second = KeptNames.displayName(sheep, ask);
		assertNotSame(first, second);
		assertEquals("Sheep", second.getString());
		assertEquals(2, asked);
	}

	@Test
	void entitiesKeepTheirOwnNames() throws Exception {
		GuiFeatures.init(new VanadiumConfig());
		KeptNames.beginFrame();
		Entity one = entity(), two = entity();
		KeptNames.displayName(one, ask);
		KeptNames.displayName(two, args -> null);
		assertNull(KeptNames.displayName(two, args -> null));
		assertEquals("Sheep", KeptNames.displayName(one, ask).getString());
	}
}
