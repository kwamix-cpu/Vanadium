package com.vanadium.mixin.common;

import com.vanadium.core.terrain.SectionHints;
import com.vanadium.engine.common.SectionHintAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(LevelChunkSection.class)
abstract class SectionHintMixin implements SectionHintAccess {
	@Unique private SectionHints.Slot vanadium$slot;

	@Override
	public SectionHints.Slot vanadium$hints(boolean create) {
		if (create && vanadium$slot == null) vanadium$slot = new SectionHints.Slot();
		return vanadium$slot;
	}

	@ModifyVariable(argsOnly = true, ordinal = 0, method = "setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;",
		at = @At("HEAD"))
	private BlockState vanadium$invalidateBlock(BlockState state) {
		if (vanadium$slot != null) vanadium$slot.invalidate();
		return state;
	}

	@Inject(method = {"read", "recalcBlockCounts"}, at = @At("HEAD"))
	private void vanadium$invalidateSection(CallbackInfo ci) {
		if (vanadium$slot != null) vanadium$slot.invalidate();
	}
}
