package com.vanadium.mixin.client.engine;

import com.vanadium.render.instancing.StillModels;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(BlockEntity.class)
abstract class BlockEntityStillMixin implements StillModels.Holder {
	@Unique private StillModels.@Nullable Still vanadium$still;

	@Override
	public StillModels.@Nullable Still vanadium$still() {
		return vanadium$still;
	}

	@Override
	public void vanadium$still(StillModels.@Nullable Still still) {
		vanadium$still = still;
	}
}
