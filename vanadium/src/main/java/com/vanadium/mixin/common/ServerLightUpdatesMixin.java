package com.vanadium.mixin.common;

import com.vanadium.engine.chunk.LightNotifications;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.Arrays;
import java.util.Set;

/** {@code onLightUpdate} for a whole batch, see {@link LightNotifications}. */
@Mixin(ServerChunkCache.class)
abstract class ServerLightUpdatesMixin implements LightNotifications.Target {
	/** Small enough that the server can stop between two tasks when its next tick is due. */
	@Unique private static final int VANADIUM$BATCH = 512;
	@Unique private static final long[] VANADIUM$NONE = {};

	@Shadow @Final private ServerChunkCache.MainThreadExecutor mainThreadProcessor;
	@Shadow @Final private Set<ChunkHolder> chunkHoldersToBroadcast;

	@Shadow private @Nullable ChunkHolder getVisibleChunkIfPresent(long key) {
		throw new AssertionError();
	}

	@Override
	public void vanadium$onLightUpdates(LightLayer layer, long[] changed, long[] setUp) {
		if (changed.length + setUp.length <= VANADIUM$BATCH) {
			vanadium$submit(layer, changed, setUp);
			return;
		}
		for (int from = 0; from < changed.length; from += VANADIUM$BATCH) {
			vanadium$submit(layer, vanadium$part(changed, from), VANADIUM$NONE);
		}
		for (int from = 0; from < setUp.length; from += VANADIUM$BATCH) {
			vanadium$submit(layer, VANADIUM$NONE, vanadium$part(setUp, from));
		}
	}

	@Unique
	private static long[] vanadium$part(long[] sections, int from) {
		return Arrays.copyOfRange(sections, from, Math.min(sections.length, from + VANADIUM$BATCH));
	}

	@Unique
	private void vanadium$submit(LightLayer layer, long[] changed, long[] setUp) {
		mainThreadProcessor.execute(() -> {
			for (long section : changed) {
				ChunkHolder holder = getVisibleChunkIfPresent(vanadium$chunk(section));
				if (holder != null && holder.sectionLightChanged(layer, SectionPos.y(section))) {
					chunkHoldersToBroadcast.add(holder);
				}
			}
			for (long section : setUp) {
				ChunkHolder holder = getVisibleChunkIfPresent(vanadium$chunk(section));
				if (holder != null && vanadium$setUp(holder, layer, SectionPos.y(section))) {
					chunkHoldersToBroadcast.add(holder);
				}
			}
		});
	}

	@Unique
	private static boolean vanadium$setUp(ChunkHolder holder, LightLayer layer, int sectionY) {
		return (Object) holder instanceof LightNotifications.Holder target ? target.vanadium$sectionLightSetUp(layer, sectionY)
			: holder.sectionLightChanged(layer, sectionY);
	}

	@Unique
	private static long vanadium$chunk(long section) {
		return ChunkPos.pack(SectionPos.x(section), SectionPos.z(section));
	}
}
