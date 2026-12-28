package com.vanadium.mixin.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WavePLightPacketOwnershipTest {

	private static final class DummyLightData extends LightPacketOwnershipMixin {
	}

	@Test
	void networkDecodedPacketOnlyClaimsWhenNetworkOwnershipAllowed() {
		DummyLightData blocked = new DummyLightData();
		// Memory connection / replay mod: network-decoded claim must be refused and state left unclaimed.
		assertFalse(blocked.vanadium$claimByteOwnership(false, true));
		assertFalse(blocked.vanadium$claimByteOwnership(false, false));

		// Remote non-memory connection without replay mod: claims exactly once.
		assertTrue(blocked.vanadium$claimByteOwnership(true, false));
		// Second claim must always fail and trigger clone().
		assertFalse(blocked.vanadium$claimByteOwnership(true, true));
		assertFalse(blocked.vanadium$claimByteOwnership(true, false));
	}

	@Test
	void serverConstructedPacketOnlyClaimsInPrivateUnpublishedSingleplayer() throws Exception {
		DummyLightData packet = new DummyLightData();
		var mark = LightPacketOwnershipMixin.class.getDeclaredMethod(
			"vanadium$markServerConstructed",
			net.minecraft.world.level.ChunkPos.class,
			net.minecraft.world.level.lighting.LevelLightEngine.class,
			java.util.BitSet.class,
			java.util.BitSet.class,
			org.spongepowered.asm.mixin.injection.callback.CallbackInfo.class
		);
		mark.setAccessible(true);
		mark.invoke(packet, null, null, null, null, null);

		// Published LAN / dedicated / missing integrated server (allowLocal == false) must clone safely.
		assertFalse(packet.vanadium$claimByteOwnership(true, false));
		assertFalse(packet.vanadium$claimByteOwnership(false, false));
		// Private unpublished singleplayer memory connection (allowLocal == true) may claim once.
		assertTrue(packet.vanadium$claimByteOwnership(false, true));
		// Subsequent claims must fail.
		assertFalse(packet.vanadium$claimByteOwnership(false, true));
	}
}
