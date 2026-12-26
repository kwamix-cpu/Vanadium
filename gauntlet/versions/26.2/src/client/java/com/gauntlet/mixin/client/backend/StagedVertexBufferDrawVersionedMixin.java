package com.gauntlet.mixin.client.backend;

import com.gauntlet.render.backend.StagedDrawVersionedAccess;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(targets = "net.minecraft.client.renderer.StagedVertexBuffer$Draw")
abstract class StagedVertexBufferDrawVersionedMixin implements StagedDrawVersionedAccess {
	@Shadow @Final @Mutable private VertexFormat format;
	@Shadow @Final @Mutable private PrimitiveTopology primitiveTopology;

	@Override
	public void gauntlet$setFormatAndTopology(VertexFormat format, PrimitiveTopology topology) {
		this.format = format;
		this.primitiveTopology = topology;
	}

	@Override
	public void gauntlet$clearFormatAndTopology() {
		this.format = null;
		this.primitiveTopology = null;
	}
}
