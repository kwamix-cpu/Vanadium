package com.vanadium.mixin.client.engine;

import com.vanadium.core.terrain.BlockValidity;
import java.util.Set;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity")
abstract class BoundTickingBlockEntityMixin {
	@Unique private BlockEntityType<?> vanadium$type;
	@Unique private Set<Block> vanadium$valid;
	@Unique private Block vanadium$block;

	@Redirect(method = "tick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/block/entity/BlockEntityType;isValid(Lnet/minecraft/world/level/block/state/BlockState;)Z"))
	private boolean vanadium$validBlock(BlockEntityType<?> type, BlockState state) {
		if (type.getClass() != BlockEntityType.class || !((Object) type instanceof BlockEntityTypeAccessor access)) {
			return type.isValid(state);
		}
		Set<Block> valid = access.vanadium$validBlocks();
		Block block = state.getBlock();
		if (block == vanadium$block && type == vanadium$type && valid == vanadium$valid) return true;
		if (!type.isValid(state)) return false;
		if (BlockValidity.stable(valid)) {
			vanadium$block = block;
			vanadium$type = type;
			vanadium$valid = valid;
		}
		return true;
	}
}
