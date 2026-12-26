package com.vanadium.mixin.client.backend;

import com.vanadium.core.render.FramebufferLookup;
import com.vanadium.render.backend.DispatchSettings;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.opengl.DirectStateAccess;
import com.mojang.blaze3d.opengl.FrameBufferAttachment;
import com.mojang.blaze3d.opengl.FrameBufferCache;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FrameBufferCache.class)
abstract class FrameBufferCacheMixin {
	@Unique private final FramebufferLookup vanadium$recentFramebuffers = new FramebufferLookup();

	@Inject(method = "getFbo", at = @At("HEAD"), cancellable = true)
	private void vanadium$findSingleColorFbo(DirectStateAccess access, List<FrameBufferAttachment> colors,
			FrameBufferAttachment depth, CallbackInfoReturnable<Integer> cir) {
		if (!DispatchSettings.glDispatch() || colors.size() != 1) return;
		int depthId = depth == null ? 0 : depth.glId();
		// Vanilla distinguishes an absent depth attachment from a present GL name of zero.
		if (!FramebufferLookup.cacheableDepth(depth != null, depthId, 0)) return;
		FrameBufferAttachment color = colors.getFirst();
		int cached = vanadium$recentFramebuffers.find(color == null ? 0 : color.glId(),
			color == null ? 0 : color.fboMipLevel(), depthId, depth == null ? 0 : depth.fboMipLevel());
		if (cached != 0) cir.setReturnValue(cached);
	}

	@Inject(method = "getFbo", at = @At("RETURN"))
	private void vanadium$rememberSingleColorFbo(DirectStateAccess access, List<FrameBufferAttachment> colors,
			FrameBufferAttachment depth, CallbackInfoReturnable<Integer> cir) {
		if (!DispatchSettings.glDispatch() || colors.size() != 1) return;
		int depthId = depth == null ? 0 : depth.glId();
		if (!FramebufferLookup.cacheableDepth(depth != null, depthId, 0)) return;
		FrameBufferAttachment color = colors.getFirst();
		vanadium$recentFramebuffers.remember(color == null ? 0 : color.glId(),
			color == null ? 0 : color.fboMipLevel(), depthId, depth == null ? 0 : depth.fboMipLevel(), cir.getReturnValueI());
	}

	@WrapOperation(method = "destroyFbo", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/opengl/GlStateManager;_glDeleteFramebuffers(I)V"))
	private void vanadium$forgetDeletedFbo(int framebuffer, Operation<Void> original) {
		vanadium$recentFramebuffers.remove(framebuffer);
		original.call(framebuffer);
	}
}
