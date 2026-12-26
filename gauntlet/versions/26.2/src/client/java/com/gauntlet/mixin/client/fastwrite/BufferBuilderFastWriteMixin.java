package com.gauntlet.mixin.client.fastwrite;

import com.gauntlet.render.fastwrite.FastBufferLayout;
import com.gauntlet.render.fastwrite.FastBufferState;
import com.gauntlet.render.fastwrite.FastQuadWriter;
import com.gauntlet.render.fastwrite.FastVertexLayout;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BufferBuilder.class)
abstract class BufferBuilderFastWriteMixin implements VertexConsumer, FastBufferLayout {
	@Unique private FastVertexLayout gauntlet$fastLayout;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void gauntlet$verifyQuadLayout(ByteBufferBuilder storage, PrimitiveTopology topology, VertexFormat format,
			CallbackInfo ci) {
		if (this instanceof FastBufferState builder) {
			if (topology == PrimitiveTopology.QUADS) {
				gauntlet$fastLayout = FastVertexLayout.validate(format, builder);
			} else if (topology == PrimitiveTopology.LINES) {
				gauntlet$fastLayout = FastVertexLayout.validateLines(format, builder);
			}
		}
	}

	@Override
	public FastVertexLayout gauntlet$layout() {
		return gauntlet$fastLayout;
	}

	@Override
	public void putBakedQuad(PoseStack.Pose pose, BakedQuad quad, QuadInstance instance) {
		if (!FastQuadWriter.write(this, pose, quad, instance)) {
			VertexConsumer.super.putBakedQuad(pose, quad, instance);
		}
	}

	@Override
	public void putBlockBakedQuad(float x, float y, float z, BakedQuad quad, QuadInstance instance) {
		if (!FastQuadWriter.writeBlock(this, x, y, z, quad, instance)) {
			VertexConsumer.super.putBlockBakedQuad(x, y, z, quad, instance);
		}
	}
}
