package com.gauntlet.mixin.client.engine;

import com.gauntlet.core.terrain.BlockValidity;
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
	@Unique private BlockEntityType<?> gauntlet$type;
	@Unique private Set<Block> gauntlet$valid;
	@Unique private Block gauntlet$block;

	@Redirect(method = "tick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/block/entity/BlockEntityType;isValid(Lnet/minecraft/world/level/block/state/BlockState;)Z"))
	private boolean gauntlet$validBlock(BlockEntityType<?> type, BlockState state) {
		if (type.getClass() != BlockEntityType.class || !((Object) type instanceof BlockEntityTypeAccessor access)) {
			return type.isValid(state);
		}
		Set<Block> valid = access.gauntlet$validBlocks();
		Block block = state.getBlock();
		if (block == gauntlet$block && type == gauntlet$type && valid == gauntlet$valid) return true;
		if (!type.isValid(state)) return false;
		if (BlockValidity.stable(valid)) {
			gauntlet$block = block;
			gauntlet$type = type;
			gauntlet$valid = valid;
		}
		return true;
	}
}
