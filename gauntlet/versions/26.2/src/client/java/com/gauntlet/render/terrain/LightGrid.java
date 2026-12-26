package com.gauntlet.render.terrain;

import com.gauntlet.mixin.ClientMixinIntrospection;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.lighting.LightEngine;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;

/**
 * Everything smooth lighting asks about a block, packed into one int per cell for a section and the
 * two blocks around it, and filled the first time a cell is read. Neighbouring faces share most of
 * their samples, so a section reads each block and light value once instead of dozens of times.
 *
 * <p>The idea of a flat packed light cache comes from Embeddium's {@code ArrayLightDataCache}
 * (LGPL-3.0). The layout and the values are different, because Minecraft 26.2 lights blocks
 * differently from the versions that code was written for.
 */
final class LightGrid {
	static final int SIZE = 20;
	static final int BORDER = 2;
	/** Index step per {@link net.minecraft.core.Direction} ordinal. */
	static final int[] STEP = {-SIZE * SIZE, SIZE * SIZE, -SIZE, SIZE, -1, 1};

	/** Mods that replace the light engine may keep their data elsewhere, so those are asked per block. */
	private static final boolean STORED_LIGHT_READABLE = !ClientMixinIntrospection.hasHooksBesidesFabric(LevelLightEngine.class)
		&& !ClientMixinIntrospection.hasHooksBesidesFabric(LightEngine.class)
		&& !ClientMixinIntrospection.hasHooksBesidesFabric(LayerLightSectionStorage.class);

	private static final int SHADE_SHIFT = 16;
	static final int CLEAR = 1 << 24;
	static final int SOLID = 1 << 25;
	private static final int PRESENT = 1 << 26;

	private final int[] cells = new int[SIZE * SIZE * SIZE];
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	private final float[] shades = new float[256];
	private int shadeCount;
	/** Light data of the section and the 26 around it, block light first. Looked up once each. */
	private final @Nullable DataLayer[] stored = new DataLayer[54];
	private long storedKnown;
	private RenderSectionRegion region;
	private int minX;
	private int minY;
	private int minZ;

	void reset(RenderSectionRegion region, int originX, int originY, int originZ) {
		Arrays.fill(this.cells, 0);
		this.storedKnown = 0;
		this.region = region;
		this.minX = originX - BORDER;
		this.minY = originY - BORDER;
		this.minZ = originZ - BORDER;
	}

	void release() {
		this.region = null;
		Arrays.fill(this.stored, null);
	}

	static int index(int x, int y, int z) {
		return ((y + BORDER) * SIZE + z + BORDER) * SIZE + x + BORDER;
	}

	int get(int index) {
		int cell = this.cells[index];
		return cell != 0 ? cell : this.load(index);
	}

	/** Light including what the block itself gives off, in the game's packed format. */
	static int light(int cell) {
		return (cell & 0xF) << 4 | (cell & 0xF0) << 16;
	}

	/** Light of the space alone, in the game's packed format. */
	static int spaceLight(int cell) {
		return (cell >> 8 & 0xF) << 4 | (cell >> 8 & 0xF0) << 16;
	}

	float shade(int cell) {
		return this.shades[cell >> SHADE_SHIFT & 0xFF];
	}

	private int load(int index) {
		int row = index / SIZE;
		BlockPos.MutableBlockPos pos = this.pos.set(this.minX + index % SIZE, this.minY + row / SIZE, this.minZ + row % SIZE);
		RenderSectionRegion region = this.region;
		BlockState state = region.getBlockState(pos);
		int block = this.brightness(LightLayer.BLOCK, 0, index % SIZE, row / SIZE, row % SIZE);
		int sky = this.brightness(LightLayer.SKY, 27, index % SIZE, row / SIZE, row % SIZE);
		int space = block | sky << 4;
		int lit = state.emissiveRendering() ? 0xFF : Math.max(block, state.getLightEmission()) | sky << 4;
		int cell = PRESENT | lit | space << 8 | this.shadeIndex(state.getShadeBrightness(region, pos)) << SHADE_SHIFT;
		if (state.getLightDampening() == 0 || !state.isViewBlocking(region, pos)) {
			cell |= CLEAR;
		}
		if (state.isSolidRender()) {
			cell |= SOLID;
		}
		this.cells[index] = cell;
		return cell;
	}

	private int brightness(LightLayer layer, int first, int x, int y, int z) {
		if (!STORED_LIGHT_READABLE) {
			return this.region.getBrightness(layer, this.pos);
		}
		int section = first + ((x + 14 >> 4) * 3 + (y + 14 >> 4)) * 3 + (z + 14 >> 4);
		if ((this.storedKnown & 1L << section) == 0) {
			this.storedKnown |= 1L << section;
			this.stored[section] = this.region.getLightEngine().getLayerListener(layer).getDataLayerData(SectionPos.of(this.pos));
		}
		DataLayer data = this.stored[section];
		// Without data the answer depends on the sections above, so the engine works it out.
		return data != null ? data.get(x + 14 & 15, y + 14 & 15, z + 14 & 15) : this.region.getBrightness(layer, this.pos);
	}

	private int shadeIndex(float shade) {
		int count = this.shadeCount;
		for (int i = 0; i < count; i++) {
			if (this.shades[i] == shade) {
				return i;
			}
		}
		if (count == this.shades.length) {
			throw new IllegalStateException("Too many distinct block shade values");
		}
		this.shades[count] = shade;
		this.shadeCount = count + 1;
		return count;
	}
}
