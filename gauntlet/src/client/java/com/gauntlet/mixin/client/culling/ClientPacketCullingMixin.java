package com.gauntlet.mixin.client.culling;

import com.gauntlet.engine.common.LightPacketOwnership;
import com.gauntlet.render.culling.EntityOcclusionManager;
import java.util.BitSet;
import java.util.Iterator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacketData;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Targeted occlusion invalidation on multiplayer chunk/section packets: avoids wiping the entire
 * section opacity cache and particle light cache on every incoming chunk stream or multi-block
 * update packet.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketCullingMixin {
	@Shadow
	private ClientLevel level;

	@Unique
	private boolean gauntlet$canTakeLightBytes;

	@Inject(method = "applyLightData", at = @At("HEAD"))
	private void gauntlet$claimLightPacketBytes(
		int x, int z, ClientboundLightUpdatePacketData lightData, boolean trustEdges, CallbackInfo ci
	) {
		if ((Object) lightData instanceof LightPacketOwnership own) {
			IntegratedServer server = Minecraft.getInstance().getSingleplayerServer();
			boolean allowLocal = server == null || !server.isPublished();
			this.gauntlet$canTakeLightBytes = own.gauntlet$claimByteOwnership(allowLocal);
		} else {
			this.gauntlet$canTakeLightBytes = false;
		}
	}

	@Inject(method = "applyLightData", at = @At("RETURN"))
	private void gauntlet$releaseLightPacketBytes(
		int x, int z, ClientboundLightUpdatePacketData lightData, boolean trustEdges, CallbackInfo ci
	) {
		this.gauntlet$canTakeLightBytes = false;
	}

	/**
	 * @author Gauntlet
	 * @reason Transfers exclusively owned packet nibble {@code byte[]} buffers directly into
	 *         {@link DataLayer} without cloning 2 KB per section on the render thread (~13.9 MB/6 s
	 *         saved during chunk/light streaming) while falling back to {@code raw.clone()} whenever
	 *         a packet may be shared (e.g. published LAN server or replay).
	 */
	@Overwrite
	private void readSectionList(
		int chunkX,
		int chunkZ,
		LevelLightEngine lightEngine,
		LightLayer layer,
		BitSet yMask,
		BitSet emptyYMask,
		Iterator<byte[]> updates,
		boolean trustEdges
	) {
		boolean takeOwned = this.gauntlet$canTakeLightBytes;
		int count = lightEngine.getLightSectionCount();
		int minSection = lightEngine.getMinLightSection();
		for (int i = 0; i < count; i++) {
			int sectionY = minSection + i;
			boolean hasData = yMask.get(i);
			boolean isEmpty = emptyYMask.get(i);
			if (hasData || isEmpty) {
				DataLayer dataLayer;
				if (hasData) {
					byte[] raw = updates.next();
					dataLayer = new DataLayer(takeOwned ? raw : raw.clone());
				} else {
					dataLayer = new DataLayer();
				}
				lightEngine.queueSectionData(layer, SectionPos.of(chunkX, sectionY, chunkZ), dataLayer);
				if (trustEdges) {
					this.level.setSectionDirtyWithNeighbors(chunkX, sectionY, chunkZ);
				}
			}
		}
	}

	@Inject(method = "handleEntityLinkPacket", at = @At("RETURN"))
	private void gauntlet$leash(ClientboundSetEntityLinkPacket packet, CallbackInfo ci) {
		EntityOcclusionManager.leashPacket(packet.getDestId());
	}

	@Inject(method = "handleChunkBlocksUpdate", at = @At("RETURN"))
	private void gauntlet$sectionBlocks(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
		SectionPos pos = ((SectionBlocksUpdatePacketAccessor) packet).gauntlet$sectionPos();
		if (pos != null) {
			EntityOcclusionManager.sectionChanged(pos.x(), pos.y(), pos.z());
		} else {
			EntityOcclusionManager.terrainChanged();
		}
	}

	@Inject(method = "handleLevelChunkWithLight", at = @At("RETURN"))
	private void gauntlet$chunkWithLight(ClientboundLevelChunkWithLightPacket packet, CallbackInfo ci) {
		LevelChunkWithLightPacketAccessor acc = (LevelChunkWithLightPacketAccessor) (Object) packet;
		EntityOcclusionManager.chunkChanged(acc.gauntlet$x(), acc.gauntlet$z());
	}

	@Inject(method = "handleForgetLevelChunk", at = @At("RETURN"))
	private void gauntlet$forgetChunk(ClientboundForgetLevelChunkPacket packet, CallbackInfo ci) {
		EntityOcclusionManager.chunkChanged(packet.pos().x(), packet.pos().z());
	}

	@Inject(method = {"handleSetEntityPassengersPacket", "handleEntityLinkPacket",
		"handleSetPlayerTeamPacket", "handleSetDisplayObjective", "handleSetScore", "handleResetScore",
		"handleAddObjective"}, at = @At("RETURN"))
	private void gauntlet$invalidateExclusions(CallbackInfo ci) {
		EntityOcclusionManager.invalidateExclusions();
	}
}
