package com.vanadium.mixin.client.backend;

import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(CommandEncoder.class)
public interface CommandEncoderBackendAccessor {
	@Accessor("backend")
	CommandEncoderBackend vanadium$backend();

	@Accessor("isInRenderPass")
	boolean vanadium$isInRenderPass();
}
