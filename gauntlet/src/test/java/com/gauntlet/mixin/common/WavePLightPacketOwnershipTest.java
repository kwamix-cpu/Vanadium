package com.gauntlet.mixin.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WavePLightPacketOwnershipTest {

	private static final class DummyLightData extends LightPacketOwnershipMixin {
	}

	@Test
	void networkDecodedPacketCanBeClaimedOnceRegardlessOfLanFlag() {
		DummyLightData packet = new DummyLightData();
		// Network-decoded packets start at state 0: safe even when allowLocalServerPacket == false.
		assertTrue(packet.gauntlet$claimByteOwnership(false));
		// Second claim (e.g. replay) must always fail and trigger clone().
		assertFalse(packet.gauntlet$claimByteOwnership(true));
		assertFalse(packet.gauntlet$claimByteOwnership(false));
	}

	@Test
	void serverConstructedPacketOnlyClaimsInUnpublishedSingleplayer() throws Exception {
		DummyLightData packet = new DummyLightData();
		var mark = LightPacketOwnershipMixin.class.getDeclaredMethod(
			"gauntlet$markServerConstructed",
			net.minecraft.world.level.ChunkPos.class,
			net.minecraft.world.level.lighting.LevelLightEngine.class,
			java.util.BitSet.class,
			java.util.BitSet.class,
			org.spongepowered.asm.mixin.injection.callback.CallbackInfo.class
		);
		mark.setAccessible(true);
		mark.invoke(packet, null, null, null, null, null);

		// Published LAN server (allowLocal == false) must clone safely and leave state unclaimed.
		assertFalse(packet.gauntlet$claimByteOwnership(false));
		// Unpublished singleplayer (allowLocal == true) may claim once.
		assertTrue(packet.gauntlet$claimByteOwnership(true));
		// Subsequent claims must fail.
		assertFalse(packet.gauntlet$claimByteOwnership(true));
	}
}
