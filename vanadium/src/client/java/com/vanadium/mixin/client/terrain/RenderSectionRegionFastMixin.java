package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.SectionCopyFastAccess;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Eliminates duplicate {@code BlockPos.getX/Y/Z} reads and delegates directly to
 * {@link SectionCopyFastAccess} with primitive coordinates during chunk meshing &amp; AO lighting.
 */
@Mixin(value = RenderSectionRegion.class, priority = 500)
public abstract class RenderSectionRegionFastMixin implements com.vanadium.render.terrain.SectionRegionAccess {
	@Override
	public SectionCopyFastAccess vanadium$copyAt(int x, int y, int z) {
		int index = ((x >> 4) - minSectionX) + ((y >> 4) - minSectionY) * 3 + ((z >> 4) - minSectionZ) * 9;
		return (SectionCopyFastAccess) (Object) sections[index];
	}

	@Shadow @Final private int minSectionX;
	@Shadow @Final private int minSectionY;
	@Shadow @Final private int minSectionZ;
	@Shadow @Final private SectionCopy[] sections;

	/**
	 * @author Vanadium
	 * @reason Single coordinate unpack + direct primitive SectionCopy lookup.
	 */
	@Overwrite
	public BlockState getBlockState(BlockPos pos) {
		int x = pos.getX();
		int y = pos.getY();
		int z = pos.getZ();
		int idx = ((x >> 4) - this.minSectionX)
			+ ((y >> 4) - this.minSectionY) * 3
			+ ((z >> 4) - this.minSectionZ) * 9;
		return ((SectionCopyFastAccess) (Object) this.sections[idx]).vanadium$getBlockState(x, y, z);
	}

	/**
	 * @author Vanadium
	 * @reason Single coordinate unpack + direct primitive SectionCopy lookup for fluid states.
	 */
	@Overwrite
	public FluidState getFluidState(BlockPos pos) {
		int x = pos.getX();
		int y = pos.getY();
		int z = pos.getZ();
		int idx = ((x >> 4) - this.minSectionX)
			+ ((y >> 4) - this.minSectionY) * 3
			+ ((z >> 4) - this.minSectionZ) * 9;
		return ((SectionCopyFastAccess) (Object) this.sections[idx]).vanadium$getBlockState(x, y, z).getFluidState();
	}

	/**
	 * @author Vanadium
	 * @reason Single coordinate unpack; {@code SectionCopyFastMixin} (enabled with this mixin)
	 * overwrites {@code SectionCopy.getBlockEntity} with a fast empty-map bypass.
	 */
	@Overwrite
	public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
		int idx = ((pos.getX() >> 4) - this.minSectionX)
			+ ((pos.getY() >> 4) - this.minSectionY) * 3
			+ ((pos.getZ() >> 4) - this.minSectionZ) * 9;
		return this.sections[idx].getBlockEntity(pos);
	}
}
