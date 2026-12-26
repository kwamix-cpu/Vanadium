package com.gauntlet.mixin.client.engine;

import com.gauntlet.render.instancing.StillModels;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(BlockEntity.class)
abstract class BlockEntityStillMixin implements StillModels.Holder {
	@Unique private StillModels.@Nullable Still gauntlet$still;

	@Override
	public StillModels.@Nullable Still gauntlet$still() {
		return gauntlet$still;
	}

	@Override
	public void gauntlet$still(StillModels.@Nullable Still still) {
		gauntlet$still = still;
	}
}
