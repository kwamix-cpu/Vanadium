package com.gauntlet.mixin.client.backend;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.render.SubmitDepth;
import com.gauntlet.render.backend.GlRingDepth;
import com.gauntlet.render.pacing.GauntletPacerRuntime;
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

	@Unique private static final boolean GAUNTLET$BENCH = System.getProperty("gauntlet.bench.runId") != null;
	@Unique private boolean gauntlet$reportedScreenDepth;
	@Unique private int gauntlet$waitDepth = SubmitDepth.VANILLA;

	@ModifyConstant(method = "<init>", constant = @Constant(intValue = 2, ordinal = 0))
	private int gauntlet$fenceSlots(int vanillaSlots) {
		return GlRingDepth.slots();
	}

	@ModifyConstant(method = "currentSubmitSlot", constant = @Constant(longValue = 2L, ordinal = 0))
	private long gauntlet$slotModulus(long vanillaSlots) {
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
	private void gauntlet$chooseDepth(CallbackInfo ci) {
		long[] ring = fences;
		int slot = (int) (currentSubmitIndex % ring.length);
		long stale = ring[slot];
		if (stale != 0L) {
			GL33C.glDeleteSync(stale);
			ring[slot] = 0L;
		}
		int depth = SubmitDepth.select(GauntletCommon.config().backendGlThroughputQueue,
			GauntletPacerRuntime.allowGlDeepQueue(), false);
		gauntlet$waitDepth = Math.min(depth, ring.length);
		if (GAUNTLET$BENCH && !gauntlet$reportedScreenDepth && GauntletPacerRuntime.allowGlDeepQueue()) {
			var screen = net.minecraft.client.Minecraft.getInstance().gui.screen();
			if (screen != null) {
				gauntlet$reportedScreenDepth = true;
				org.slf4j.LoggerFactory.getLogger("Gauntlet/OpenGL").info("OpenGL screen={}, submitDepth={}, frameProbe={}",
					screen.getClass().getSimpleName(), gauntlet$waitDepth, GauntletPacerRuntime.allowGlFrameProbe());
			}
		}
	}

	@ModifyConstant(method = "submit", constant = @Constant(longValue = 2L, ordinal = 0))
	private long gauntlet$waitDepth(long vanillaDepth) {
		return gauntlet$waitDepth;
	}
}
