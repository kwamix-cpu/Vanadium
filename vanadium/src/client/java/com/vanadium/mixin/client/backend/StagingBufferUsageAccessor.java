package com.vanadium.mixin.client.backend;

import com.mojang.blaze3d.vertex.StagingBuffer;
import java.nio.ByteBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes the chunk staging arena's fill state and active write-buffer capacity for watermark checks. */
@Mixin(StagingBuffer.class)
public interface StagingBufferUsageAccessor {
	@Accessor("nextWriteOffset")
	int vanadium$nextWriteOffset();

	@Accessor("usedBufferCount")
	int vanadium$usedBufferCount();

	@Invoker("getWriteBuffer")
	ByteBuffer vanadium$getWriteBuffer();
}
