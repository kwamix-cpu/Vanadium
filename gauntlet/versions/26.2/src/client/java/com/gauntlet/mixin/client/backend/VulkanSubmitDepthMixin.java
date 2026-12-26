package com.gauntlet.mixin.client.backend;

import com.gauntlet.core.render.SubmitDepth;
import com.gauntlet.render.backend.VulkanEncoderBridge;
import com.mojang.blaze3d.vulkan.VulkanCommandEncoder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Sizes every submit-indexed ring of {@link VulkanCommandEncoder} for {@link SubmitDepth#MAX}
 * submits in flight and lets each submit wait for {@code next - depth}. Vanilla hard-codes 2.
 *
 * <p>Kept apart from {@code VulkanCommandEncoderMixin} so that if a Minecraft update moves one
 * of these constants, only the deeper queue stands down. A partly applied mixin can never size
 * the waits for three submits while the pools still hold two.
 */
@Mixin(VulkanCommandEncoder.class)
abstract class VulkanSubmitDepthMixin {
	// <init>: DestructionQueue(2), new VulkanCommandPool[2], the pool creation loop, and the
	// checkpoint storage ring, in bytecode order.
	@ModifyConstant(method = "<init>", constant = {
		@Constant(intValue = 2, ordinal = 0),
		@Constant(intValue = 2, ordinal = 1),
		@Constant(intValue = 2, ordinal = 2),
		@Constant(intValue = 2, ordinal = 3)
	})
	private int gauntlet$ringSlots(int vanillaSlots) {
		return SubmitDepth.MAX;
	}

	@ModifyConstant(method = "destroy", constant = @Constant(intValue = 2, ordinal = 0))
	private int gauntlet$destroyPools(int vanillaSlots) {
		return SubmitDepth.MAX;
	}

	@ModifyConstant(method = "currentCommandPool", constant = @Constant(longValue = 2L, ordinal = 0))
	private long gauntlet$poolModulus(long vanillaSlots) {
		return SubmitDepth.MAX;
	}

	// Every wait in submit() (26.4 retries the same wait once after a timeout) uses the depth
	// chosen once at the submit's HEAD, so a retry can never wait on a different submit.
	@ModifyConstant(method = "submit", constant = @Constant(longValue = 2L))
	private long gauntlet$waitDepth(long vanillaDepth) {
		return (Object) this instanceof VulkanEncoderBridge bridge ? bridge.gauntlet$submitWaitDepth() : vanillaDepth;
	}
}
