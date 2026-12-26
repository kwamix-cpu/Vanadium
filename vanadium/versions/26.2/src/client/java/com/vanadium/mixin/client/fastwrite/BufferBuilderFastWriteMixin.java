package com.vanadium.mixin.client.fastwrite;

import com.vanadium.render.fastwrite.FastBufferLayout;
import com.vanadium.render.fastwrite.FastBufferState;
import com.vanadium.render.fastwrite.FastQuadWriter;
import com.vanadium.render.fastwrite.FastVertexLayout;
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
	@Unique private FastVertexLayout vanadium$fastLayout;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$verifyQuadLayout(ByteBufferBuilder storage, PrimitiveTopology topology, VertexFormat format,
			CallbackInfo ci) {
		if (this instanceof FastBufferState builder) {
			if (topology == PrimitiveTopology.QUADS) {
				vanadium$fastLayout = FastVertexLayout.validate(format, builder);
			} else if (topology == PrimitiveTopology.LINES) {
				vanadium$fastLayout = FastVertexLayout.validateLines(format, builder);
			}
		}
	}

	@Override
	public FastVertexLayout vanadium$layout() {
		return vanadium$fastLayout;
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
