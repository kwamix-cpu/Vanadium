package com.gauntlet.mixin.common;

import com.gauntlet.core.terrain.SectionHints;
import com.gauntlet.engine.common.SectionHintAccess;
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
	@Unique private SectionHints.Slot gauntlet$slot;

	@Override
	public SectionHints.Slot gauntlet$hints(boolean create) {
		if (create && gauntlet$slot == null) gauntlet$slot = new SectionHints.Slot();
		return gauntlet$slot;
	}

	@ModifyVariable(argsOnly = true, ordinal = 0, method = "setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;",
		at = @At("HEAD"))
	private BlockState gauntlet$invalidateBlock(BlockState state) {
		if (gauntlet$slot != null) gauntlet$slot.invalidate();
		return state;
	}

	@Inject(method = {"read", "recalcBlockCounts"}, at = @At("HEAD"))
	private void gauntlet$invalidateSection(CallbackInfo ci) {
		if (gauntlet$slot != null) gauntlet$slot.invalidate();
	}
}
