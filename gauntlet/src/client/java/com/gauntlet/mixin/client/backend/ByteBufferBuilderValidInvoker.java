package com.gauntlet.mixin.client.backend;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ByteBufferBuilder.class)
public interface ByteBufferBuilderValidInvoker {
	@Invoker("isValid")
	boolean gauntlet$isValid(int generation);

	@Accessor("pointer")
	long gauntlet$pointer();
}
