package com.gauntlet.mixin.client.backend;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.MappableRingBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Expands per-frame {@link MappableRingBuffer}s from 3 to 4 rotating slots. Uniform storages
 * rotate after the frame's submit, so a slot's fence belongs to the following submit; with three
 * submits in flight ({@code SubmitDepth.MAX}) the third slot would otherwise block in
 * {@code currentBuffer()} on a fence the GPU has not reached yet.
 *
 * <p>Large rings (the 98 MiB chunk staging buffer) rotate only when full, not per frame, and keep
 * vanilla's three slots instead of pinning another buffer of host memory.
 */
@Mixin(MappableRingBuffer.class)
abstract class MappableRingBufferDepthMixin {
	@Unique private static final int GAUNTLET$BUFFER_COUNT = 4;
	@Unique private static final int GAUNTLET$MAX_EXPANDED_BYTES = 8 << 20;

	/** Slot count chosen in the constructor; 0 only if construction never reached the arrays. */
	@Unique private int gauntlet$slots;

	// <init>: the buffer and fence array sizes and the buffer creation loop.
	@ModifyConstant(method = "<init>", constant = {
		@Constant(intValue = 3, ordinal = 0),
		@Constant(intValue = 3, ordinal = 1),
		@Constant(intValue = 3, ordinal = 2)
	})
	private int gauntlet$expandSlots(int vanillaCount, @Local(argsOnly = true, ordinal = 1) int size) {
		int slots = size > 0 && size <= GAUNTLET$MAX_EXPANDED_BYTES ? GAUNTLET$BUFFER_COUNT : vanillaCount;
		this.gauntlet$slots = slots;
		return slots;
	}

	@ModifyConstant(method = {"rotate", "close"}, constant = @Constant(intValue = 3, ordinal = 0))
	private int gauntlet$slotCount(int vanillaCount) {
		return this.gauntlet$slots > 0 ? this.gauntlet$slots : vanillaCount;
	}
}
