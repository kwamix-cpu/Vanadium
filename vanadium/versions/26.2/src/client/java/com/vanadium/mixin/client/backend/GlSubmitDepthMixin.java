package com.vanadium.mixin.client.backend;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.render.SubmitDepth;
import com.vanadium.render.backend.GlDxgiAsyncPresenter;
import com.vanadium.render.backend.GlEncoderBridge;
import com.vanadium.render.backend.GlRingDepth;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import org.lwjgl.opengl.GL33C;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets uncapped OpenGL frames keep three submits in flight. The fence ring and the persistent
 * mapping's rotations grow together ({@link GlRingDepth}); each submit then waits for
 * {@code next - depth} instead of {@code next - 2}. {@code GlCommandEncoderMixin.awaitSubmit}
 * indexes and retires fences by {@code fences.length}, so it needs no change.
 */
@Mixin(targets = "com.mojang.blaze3d.opengl.GlCommandEncoder")
abstract class GlSubmitDepthMixin {
	@Shadow @Final private long[] fences;
	@Shadow private long currentSubmitIndex;

	@Unique private static final boolean VANADIUM$BENCH = System.getProperty("vanadium.bench.runId") != null;
	@Unique private boolean vanadium$reportedScreenDepth;
	@Unique private int vanadium$waitDepth = SubmitDepth.VANILLA;

	@ModifyConstant(method = "<init>", constant = @Constant(intValue = 2, ordinal = 0))
	private int vanadium$fenceSlots(int vanillaSlots) {
		return this instanceof GlEncoderBridge ? GlRingDepth.slots() : vanillaSlots;
	}

	@ModifyConstant(method = "currentSubmitSlot", constant = @Constant(longValue = 2L, ordinal = 0))
	private long vanadium$slotModulus(long vanillaSlots) {
		return fences.length;
	}

	/**
	 * After a deep submit the next shallower one skips a wait, so the fence of
	 * {@code currentSubmitIndex - slots} can still occupy the slot vanilla is about to fill. Every
	 * depth waits for at least {@code next - slots}, and fences signal in order, so it has
	 * completed: delete it instead of leaking the sync object.
	 */
	// At the fence creation site the device has made its GL context current (26.4+).
	@Inject(method = "submit", at = @At(value = "INVOKE", target = "Lorg/lwjgl/opengl/GL33C;glFenceSync(II)J"))
	private void vanadium$chooseDepth(CallbackInfo ci) {
		long[] ring = fences;
		int slot = (int) (currentSubmitIndex % ring.length);
		long stale = ring[slot];
		if (stale != 0L) {
			GL33C.glDeleteSync(stale);
			ring[slot] = 0L;
		}
		int desired = this instanceof GlEncoderBridge
			? SubmitDepth.select(VanadiumCommon.config().backendGlThroughputQueue,
				VanadiumPacerRuntime.allowGlDeepQueue(), false, GlDxgiAsyncPresenter.ownsCurrentFrame())
			: SubmitDepth.VANILLA;
		int ramped = SubmitDepth.ramp(vanadium$waitDepth, desired);
		vanadium$waitDepth = Math.min(ramped, ring.length);
		if (VANADIUM$BENCH && !vanadium$reportedScreenDepth && VanadiumPacerRuntime.allowGlDeepQueue()) {
			var screen = net.minecraft.client.Minecraft.getInstance().gui.screen();
			if (screen != null) {
				vanadium$reportedScreenDepth = true;
				org.slf4j.LoggerFactory.getLogger("Vanadium/OpenGL").info("OpenGL screen={}, submitDepth={}, frameProbe={}",
					screen.getClass().getSimpleName(), vanadium$waitDepth, VanadiumPacerRuntime.allowGlFrameProbe());
			}
		}
	}

	@ModifyConstant(method = "submit", constant = @Constant(longValue = 2L, ordinal = 0))
	private long vanadium$waitDepth(long vanillaDepth) {
		return vanadium$waitDepth;
	}
}
