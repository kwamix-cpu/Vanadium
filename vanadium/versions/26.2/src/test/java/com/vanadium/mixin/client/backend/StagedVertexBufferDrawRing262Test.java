package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.StagedDrawExecuteInfoCache;
import com.mojang.blaze3d.IndexType;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class StagedVertexBufferDrawRing262Test {
	@Test
	void fourSlotRingCachesRotatingBuffersAndClearsCleanly() {
		StagedDrawExecuteInfoCache cache = new StagedVertexBufferDrawMixin() {};
		StagedVertexBuffer.ExecuteInfo[] infos = new StagedVertexBuffer.ExecuteInfo[4];
		for (int i = 0; i < 4; i++) {
			infos[i] = new StagedVertexBuffer.ExecuteInfo(null, null, IndexType.SHORT, i * 4, i * 6, 6);
			cache.vanadium$storeExecuteInfo(infos[i], null, null);
		}
		for (int i = 0; i < 4; i++) {
			assertSame(infos[i], cache.vanadium$findExecuteInfo(null, null, IndexType.SHORT, i * 4, i * 6, 6, null));
		}
		// Fifth distinct entry overwrites slot 0 while keeping slots 1..3 warm.
		var fifth = new StagedVertexBuffer.ExecuteInfo(null, null, IndexType.INT, 99, 0, 12);
		cache.vanadium$storeExecuteInfo(fifth, null, null);
		assertNull(cache.vanadium$findExecuteInfo(null, null, IndexType.SHORT, 0, 0, 6, null));
		assertSame(fifth, cache.vanadium$findExecuteInfo(null, null, IndexType.INT, 99, 0, 12, null));
		assertSame(infos[3], cache.vanadium$findExecuteInfo(null, null, IndexType.SHORT, 12, 18, 6, null));

		cache.vanadium$clearExecuteInfoCache();
		assertNull(cache.vanadium$findExecuteInfo(null, null, IndexType.INT, 99, 0, 12, null));
	}
}
