package com.gauntlet.mixin.common.worldgen;

import com.gauntlet.engine.worldgen.BlenderDensityAccumulator;
import com.gauntlet.engine.worldgen.BlendingDataFastAccess;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.blending.BlendingData;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Eliminates the per-call {@code MutableDouble}, {@code MutableObject}, and capturing lambda
 * allocations inside {@link Blender#blendBiome} and {@link Blender#blendDensity}, while preserving
 * vanilla's exact cell lookup, border tie-breaking, and floating-point blending math.
 */
@Mixin(Blender.class)
abstract class BlenderFastMixin {
	@Shadow @Final private static NormalNoise SHIFT_NOISE;
	@Shadow @Final private static int HEIGHT_BLENDING_RANGE_CELLS;
	@Shadow @Final private Long2ObjectOpenHashMap<BlendingData> heightAndBiomeBlendingData;
	@Shadow @Final private Long2ObjectOpenHashMap<BlendingData> densityBlendingData;

	// Flat biome-column table built once lazily in exact fastIterator order (preserves strict-< tie-breaking).
	@Unique private boolean gauntlet$biomeColsReady;
	@Unique private int gauntlet$biomeColCount;
	@Unique private int[] gauntlet$colQX;
	@Unique private int[] gauntlet$colQZ;
	@Unique private int[] gauntlet$colMinQ;
	@Unique private int[] gauntlet$colMaxQ;
	@Unique private List<Holder<Biome>>[] gauntlet$colBiomes;
	// 4x4 direct-mapped SHIFT_NOISE cache: one chunk has 16 unique (quartX, quartZ) columns vs ~1,536 calls.
	@Unique private int[] gauntlet$shiftX;
	@Unique private int[] gauntlet$shiftZ;
	@Unique private double[] gauntlet$shiftVal;
	@Unique private int gauntlet$shiftValidMask;

	@Unique
	private double gauntlet$getDensityAtChunk(int chunkX, int chunkZ, int quartX, int cellY, int quartZ) {
		BlendingData data = this.heightAndBiomeBlendingData.get(ChunkPos.pack(chunkX, chunkZ));
		if (data != null) {
			return ((BlendingDataFastAccess) (Object) data).gauntlet$getDensity(
				quartX - QuartPos.fromSection(chunkX), cellY, quartZ - QuartPos.fromSection(chunkZ));
		}
		return Double.MAX_VALUE;
	}

	@Unique
	private double gauntlet$getDirectDensity(int quartX, int cellY, int quartZ) {
		int chunkX = QuartPos.toSection(quartX);
		int chunkZ = QuartPos.toSection(quartZ);
		boolean xOnBorder = (quartX & 3) == 0;
		boolean zOnBorder = (quartZ & 3) == 0;
		double value = gauntlet$getDensityAtChunk(chunkX, chunkZ, quartX, cellY, quartZ);
		if (value == Double.MAX_VALUE) {
			if (xOnBorder && zOnBorder) {
				value = gauntlet$getDensityAtChunk(chunkX - 1, chunkZ - 1, quartX, cellY, quartZ);
			}
			if (value == Double.MAX_VALUE) {
				if (xOnBorder) {
					value = gauntlet$getDensityAtChunk(chunkX - 1, chunkZ, quartX, cellY, quartZ);
				}
				if (value == Double.MAX_VALUE && zOnBorder) {
					value = gauntlet$getDensityAtChunk(chunkX, chunkZ - 1, quartX, cellY, quartZ);
				}
			}
		}
		return value;
	}

	/**
	 * @author Gauntlet
	 * @reason Zero-allocation ThreadLocal accumulator + coarse chunk AABB pruning for density blending.
	 */
	@Overwrite
	public double blendDensity(DensityFunction.FunctionContext context, double initialDensity) {
		int quartX = QuartPos.fromBlock(context.blockX());
		int cellY = context.blockY() / 8;
		int quartZ = QuartPos.fromBlock(context.blockZ());
		// Exact-cell lookup reads heightAndBiomeBlendingData, so it must run before checking densityBlendingData.
		if (!this.heightAndBiomeBlendingData.isEmpty()) {
			double direct = gauntlet$getDirectDensity(quartX, cellY, quartZ);
			if (direct != Double.MAX_VALUE) {
				return direct;
			}
		}
		if (this.densityBlendingData.isEmpty()) {
			return initialDensity;
		}
		BlenderDensityAccumulator acc = BlenderDensityAccumulator.resetFor(quartX, cellY, quartZ);
		this.densityBlendingData.forEach(acc);
		if (acc.closestDist == Double.POSITIVE_INFINITY) {
			return initialDensity;
		}
		double avgDensity = acc.weightedDensity / acc.totalWeight;
		double alpha = Mth.clamp(acc.closestDist / 3.0, 0.0, 1.0);
		return Mth.lerp(alpha, avgDensity, initialDensity);
	}

	@Unique
	@SuppressWarnings("unchecked")
	private void gauntlet$initBiomeColumns() {
		int cap = Math.max(16, this.heightAndBiomeBlendingData.size() * 8);
		int[] qx = new int[cap];
		int[] qz = new int[cap];
		int[] minQs = new int[cap];
		int[] maxQs = new int[cap];
		List<Holder<Biome>>[] biomes = new List[cap];
		int count = 0;

		ObjectIterator<Long2ObjectMap.Entry<BlendingData>> it =
			Long2ObjectMaps.fastIterator(this.heightAndBiomeBlendingData);
		while (it.hasNext()) {
			Long2ObjectMap.Entry<BlendingData> entry = it.next();
			BlendingData data = entry.getValue();
			if (data == null) {
				continue;
			}
			long chunkKey = entry.getLongKey();
			int baseQX = QuartPos.fromSection(ChunkPos.getX(chunkKey));
			int baseQZ = QuartPos.fromSection(ChunkPos.getZ(chunkKey));
			BlendingDataFastAccess access = (BlendingDataFastAccess) (Object) data;
			LevelHeightAccessor area = access.gauntlet$areaWithOldGeneration();
			int minQ = QuartPos.fromBlock(area.getMinY());
			int maxQ = QuartPos.fromBlock(area.getMaxY());
			List<List<Holder<Biome>>> columns = access.gauntlet$biomes();
			for (int i = 0, n = columns.size(); i < n; i++) {
				List<Holder<Biome>> col = columns.get(i);
				if (col == null) {
					continue;
				}
				if (count == cap) {
					cap <<= 1;
					qx = java.util.Arrays.copyOf(qx, cap);
					qz = java.util.Arrays.copyOf(qz, cap);
					minQs = java.util.Arrays.copyOf(minQs, cap);
					maxQs = java.util.Arrays.copyOf(maxQs, cap);
					biomes = java.util.Arrays.copyOf(biomes, cap);
				}
				qx[count] = baseQX + access.gauntlet$cellX(i);
				qz[count] = baseQZ + access.gauntlet$cellZ(i);
				minQs[count] = minQ;
				maxQs[count] = maxQ;
				biomes[count] = col;
				count++;
			}
		}
		this.gauntlet$colQX = qx;
		this.gauntlet$colQZ = qz;
		this.gauntlet$colMinQ = minQs;
		this.gauntlet$colMaxQ = maxQs;
		this.gauntlet$colBiomes = biomes;
		this.gauntlet$biomeColCount = count;
		this.gauntlet$biomeColsReady = true;
	}

	@Unique
	private double gauntlet$shiftNoise(int quartX, int quartZ) {
		int[] sx = this.gauntlet$shiftX;
		if (sx == null) {
			sx = new int[16];
			this.gauntlet$shiftX = sx;
			this.gauntlet$shiftZ = new int[16];
			this.gauntlet$shiftVal = new double[16];
		}
		int slot = (quartX & 3) | ((quartZ & 3) << 2);
		int bit = 1 << slot;
		if ((this.gauntlet$shiftValidMask & bit) != 0 && sx[slot] == quartX && this.gauntlet$shiftZ[slot] == quartZ) {
			return this.gauntlet$shiftVal[slot];
		}
		double v = SHIFT_NOISE.getValue((double) quartX, 0.0, (double) quartZ) * 12.0;
		sx[slot] = quartX;
		this.gauntlet$shiftZ[slot] = quartZ;
		this.gauntlet$shiftVal[slot] = v;
		this.gauntlet$shiftValidMask |= bit;
		return v;
	}

	/**
	 * @author Gauntlet
	 * @reason Flat candidate column array (built lazily in fastIterator order) + 4x4 SHIFT_NOISE cache.
	 */
	@Overwrite
	private @Nullable Holder<Biome> blendBiome(int quartX, int quartY, int quartZ) {
		if (this.heightAndBiomeBlendingData.isEmpty()) {
			return null;
		}
		if (!this.gauntlet$biomeColsReady) {
			gauntlet$initBiomeColumns();
		}
		int n = this.gauntlet$biomeColCount;
		if (n == 0) {
			return null;
		}
		int range = HEIGHT_BLENDING_RANGE_CELLS;
		float rangeSq = (float) range * (float) range;
		float bestDistSq = Float.POSITIVE_INFINITY;
		Holder<Biome> closestBiome = null;

		int[] qx = this.gauntlet$colQX;
		int[] qz = this.gauntlet$colQZ;
		int[] minQs = this.gauntlet$colMinQ;
		int[] maxQs = this.gauntlet$colMaxQ;
		List<Holder<Biome>>[] biomes = this.gauntlet$colBiomes;
		for (int i = 0; i < n; i++) {
			int minQ = minQs[i];
			if (quartY < minQ || quartY > maxQs[i]) {
				continue;
			}
			float dx = (float) (quartX - qx[i]);
			float dz = (float) (quartZ - qz[i]);
			float distSq = dx * dx + dz * dz;
			if (distSq <= rangeSq && distSq < bestDistSq) {
				Holder<Biome> biome = biomes[i].get(quartY - minQ);
				if (biome != null) {
					bestDistSq = distSq;
					closestBiome = biome;
				}
			}
		}

		if (bestDistSq == Float.POSITIVE_INFINITY) {
			return null;
		}
		double closestDist = (double) (float) Math.sqrt(bestDistSq);
		double shift = gauntlet$shiftNoise(quartX, quartZ);
		double blended = Mth.clamp((closestDist + shift) / (double) (range + 1), 0.0, 1.0);
		return blended > 0.5 ? null : closestBiome;
	}
}
