package com.gauntlet.render.terrain;

import com.gauntlet.core.terrain.BitmaskFaceCuller;
import com.gauntlet.mixin.ClientMixinIntrospection;
import com.gauntlet.mixin.client.model.SingleVariantPartAccessor;
import com.gauntlet.render.culling.BlockStateCullingManager;
import com.gauntlet.render.fastwrite.TerrainQuadWriter;
import com.gauntlet.render.model.PlainBlockModel;
import com.gauntlet.visuals.AoContrast;
import com.mojang.blaze3d.vertex.BufferBuilder;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.block.BlockModelLighter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.block.dispatch.multipart.MultiPartModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.resources.model.SimpleModelWrapper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndLightGetter;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Builds the geometry of ordinary blocks straight into the section's vertex buffers. The game (and
 * Fabric's renderer, when Fabric API is installed) sends every quad of every block through general
 * machinery meant for arbitrary models. Nearly all blocks need none of that: their models are fixed
 * lists of quads, so they can be flattened once ({@link MeshPart}) and lit from a per-section cache
 * ({@link LightGrid}).
 *
 * <p>The result is the same geometry, order and light as the renderer it replaces. Any block whose
 * model, tint or renderer another mod changes is left alone and takes the normal path.
 *
 * <p>Lighting a face once and sharing it between its quads follows Embeddium's {@code AoFaceData}
 * (LGPL-3.0); the maths is that of Minecraft 26.2.
 */
public final class DirectBlockMesher {
	/** Implemented by the section compiler, which owns the layer buffers. */
	public interface Layers {
		BufferBuilder gauntlet$layer(Map<ChunkSectionLayer, BufferBuilder> started, SectionBufferBuilderPack builders, ChunkSectionLayer layer);
	}

	/**
	 * Minecraft decides whether light passes a corner by looking one block too far out, which leaves
	 * dark or bright spots on some edges. Fabric's renderer corrects that, so this does too whenever
	 * it stands in for Fabric's, and otherwise reproduces the game. Public for the equality check.
	 */
	public static volatile boolean correctedCorners = FabricLoader.getInstance().isModLoaded("fabric-renderer-indigo");

	private static final Direction[] DIRECTIONS = Direction.values();
	private static final int STATES = 1024;
	private static final int TINT_UNSET = -2;
	private static @Nullable AoTables tables;
	private static volatile @Nullable Boolean supported;

	private final LightGrid grid = new LightGrid();
	private final StateMesh[] states = new StateMesh[STATES];
	private final RandomSource random = RandomSource.createThreadLocalInstance(0L);
	private final List<BlockStateModelPart> parts = new ObjectArrayList<>();
	private final BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();
	/** Per face, lit from in front of it and from the block's own cell. */
	private final FaceLight[] faceLights = new FaceLight[12];
	private final int[] colors = new int[4];
	private final int[] lights = new int[4];
	private final BufferBuilder[] buffers = new BufferBuilder[ChunkSectionLayer.values().length];
	private final float[] faceShade = new float[6];

	private @Nullable BlockStateModelSet models;
	private @Nullable BlockColors blockColors;
	private RenderSectionRegion region;
	private Layers layers;
	private Map<ChunkSectionLayer, BufferBuilder> started;
	private SectionBufferBuilderPack builders;
	private boolean ambientOcclusion;
	private boolean cutoutLeaves;
	private boolean corrected;
	private int @Nullable [] contrast;
	private float flatShade;

	// The block being built.
	private StateMesh mesh;
	private BlockPos pos;
	private int cell;
	private int litFaces;
	private int tintIndex;
	private int tint;

	DirectBlockMesher() {
		for (int i = 0; i < 12; i++) {
			this.faceLights[i] = new FaceLight();
		}
	}

	/** The colour byte and light of a face's four corners, before any one quad is applied. */
	private static final class FaceLight {
		final float[] shade = new float[4];
		final int[] light = new int[4];
		final int[] gray = new int[4];
	}

	/** What is known about a block state for as long as its model set is loaded. */
	private static final class StateMesh {
		final BlockState state;
		final BlockStateModel model;
		final List<BlockTintSource> tints;
		/** Null if the parts depend on the position. */
		final @Nullable MeshPart only;
		final boolean onlyOcclusion;
		final boolean offset;
		final boolean leaves;
		final boolean glows;
		/** Multipart models only reveal their children once they were asked for parts. */
		boolean unverified;
		boolean usable;

		StateMesh(BlockState state, BlockStateModel model, BlockColors colors) {
			this.state = state;
			this.model = model;
			this.tints = colors.getTintSources(state);
			this.offset = state.hasOffsetFunction();
			this.leaves = state.getBlock() instanceof LeavesBlock;
			this.glows = state.getLightEmission() != 0;
			this.unverified = model.getClass() == MultiPartModel.class;
			this.usable = this.unverified || PlainBlockModel.isPlain(model);
			MeshPart only = null;
			boolean occlusion = false;
			if (this.usable && model.getClass() == SingleVariant.class) {
				SimpleModelWrapper part = (SimpleModelWrapper) ((SingleVariantPartAccessor) model).gauntlet$part();
				only = MeshPart.of(part.quads(), tables);
				occlusion = part.useAmbientOcclusion();
				// Fabric lets mods colour such a block in another way.
				this.usable = !only.tinted || !this.tints.isEmpty();
			}
			this.only = only;
			this.onlyOcclusion = occlusion;
		}
	}

	/** Whether blocks can be built here at all. Checked once: none of it changes while the game runs. */
	static boolean supported() {
		Boolean known = supported;
		if (known == null) {
			synchronized (DirectBlockMesher.class) {
				known = supported;
				if (known == null) {
					supported = known = check();
				}
			}
		}
		return known;
	}

	private static boolean check() {
		FabricLoader loader = FabricLoader.getInstance();
		for (String mod : new String[] {"sodium", "embeddium", "iris", "oculus", "vulkanmod", "canvas"}) {
			if (loader.isModLoaded(mod)) {
				return false;
			}
		}
		if (!PlainBlockModel.modelsUnhooked() || !MeshPart.Holder.class.isAssignableFrom(net.minecraft.client.resources.model.geometry.QuadCollection.class)
			|| !SingleVariantPartAccessor.class.isAssignableFrom(SingleVariant.class)) {
			return false;
		}
		for (Class<?> type : new Class<?>[] {ModelBlockRenderer.class, BlockModelLighter.class, LightCoordsUtil.class,
				LightCoordsUtil.BrightnessGetter.class, BlockAndLightGetter.class, RenderSectionRegion.class}) {
			if (ClientMixinIntrospection.hasHooksBesidesFabric(type)) {
				TerrainFeatures.LOGGER.info("Another mod changes {}, so blocks are built the normal way", type.getSimpleName());
				return false;
			}
		}
		try {
			tables = AoTables.read();
			return true;
		} catch (ReflectiveOperationException | RuntimeException changed) {
			TerrainFeatures.LOGGER.warn("Smooth lighting tables could not be read, so blocks are built the normal way", changed);
			return false;
		}
	}

	void begin(RenderSectionRegion region, int originX, int originY, int originZ, BlockStateModelSet models, BlockColors blockColors,
			boolean ambientOcclusion, boolean cutoutLeaves, Layers layers, SectionBufferBuilderPack builders) {
		if (this.models != models || this.blockColors != blockColors) {
			Arrays.fill(this.states, null);
			this.models = models;
			this.blockColors = blockColors;
		}
		this.region = region;
		this.layers = layers;
		this.builders = builders;
		this.started = null;
		this.ambientOcclusion = ambientOcclusion;
		this.cutoutLeaves = cutoutLeaves;
		this.corrected = correctedCorners;
		this.contrast = AoContrast.table();
		CardinalLighting lighting = region.cardinalLighting();
		for (int d = 0; d < 6; d++) {
			this.faceShade[d] = lighting.byFace(DIRECTIONS[d]);
		}
		this.flatShade = lighting.up();
		this.grid.reset(region, originX, originY, originZ);
	}

	void end() {
		this.region = null;
		this.layers = null;
		this.builders = null;
		this.started = null;
		this.mesh = null;
		this.pos = null;
		this.grid.release();
		Arrays.fill(this.buffers, null);
	}

	private StateMesh mesh(BlockState state) {
		StateMesh last = this.mesh;
		if (last != null && last.state == state) {
			return last;
		}
		int slot = System.identityHashCode(state) * 0x9E3779B9 >>> 22;
		StateMesh mesh = this.states[slot];
		if (mesh == null || mesh.state != state) {
			this.states[slot] = mesh = new StateMesh(state, this.models.get(state), this.blockColors);
		}
		return this.mesh = mesh;
	}

	/**
	 * Writes the block, or returns false, having written nothing, if it needs the normal path.
	 *
	 * @param hidden faces known to be covered by a neighbour, a bit per {@link Direction} ordinal
	 */
	boolean build(BlockState state, BlockPos pos, int x, int y, int z, int hidden, Map<ChunkSectionLayer, BufferBuilder> started) {
		StateMesh mesh = this.mesh(state);
		if (!mesh.usable) {
			return false;
		}
		this.started = started;
		this.pos = pos;
		this.cell = LightGrid.index(x, y, z);
		this.litFaces = 0;
		this.tintIndex = TINT_UNSET;
		MeshPart only = mesh.only;
		if (only != null) {
			int visible = this.visible(mesh, only.filled & ~hidden);
			if (visible != 0) {
				this.offsetAndEmit(mesh, only, visible, mesh.onlyOcclusion, x, y, z);
			}
			return true;
		}

		List<BlockStateModelPart> parts = this.parts;
		this.random.setSeed(state.getSeed(pos));
		mesh.model.collectParts(this.random, parts);
		try {
			if (mesh.unverified) {
				mesh.usable = PlainBlockModel.isPlain(mesh.model);
				mesh.unverified = false;
				if (!mesh.usable) {
					return false;
				}
			}
			int count = parts.size();
			int filled = 0;
			boolean tinted = false;
			for (int i = 0; i < count; i++) {
				MeshPart part = MeshPart.of(((SimpleModelWrapper) parts.get(i)).quads(), tables);
				filled |= part.filled;
				tinted |= part.tinted;
			}
			if (tinted && mesh.tints.isEmpty()) {
				return false;
			}
			int visible = this.visible(mesh, filled & ~hidden);
			if (visible != 0) {
				boolean occlusion = ((SimpleModelWrapper) parts.getFirst()).useAmbientOcclusion();
				for (int i = 0; i < count; i++) {
					MeshPart part = MeshPart.of(((SimpleModelWrapper) parts.get(i)).quads(), tables);
					this.offsetAndEmit(mesh, part, visible & part.filled, occlusion, x, y, z);
				}
			}
			return true;
		} finally {
			parts.clear();
		}
	}

	/** Drops the faces that a neighbour hides from a mask that may also have {@link MeshPart#UNCULLED}. */
	private int visible(StateMesh mesh, int faces) {
		BlockPos pos = this.pos;
		RenderSectionRegion region = this.region;
		BlockPos.MutableBlockPos neighbor = this.neighbor;
		for (int left = faces & BitmaskFaceCuller.ALL_FACES; left != 0; left &= left - 1) {
			int d = Integer.numberOfTrailingZeros(left);
			Direction direction = DIRECTIONS[d];
			neighbor.setWithOffset(pos, direction);
			if (!Block.shouldRenderFace(mesh.state, region.getBlockState(neighbor), direction)
				|| mesh.leaves && BlockStateCullingManager.cullLeafFace(region, mesh.state, direction, neighbor)) {
				faces &= ~(1 << d);
			}
		}
		return faces;
	}

	private void offsetAndEmit(StateMesh mesh, MeshPart part, int visible, boolean occlusion, float x, float y, float z) {
		if (mesh.offset) {
			Vec3 offset = mesh.state.getOffset(this.pos);
			x += (float) offset.x;
			y += (float) offset.y;
			z += (float) offset.z;
		}
		boolean smooth = this.ambientOcclusion && occlusion && !mesh.glows;
		boolean opaque = mesh.leaves && !this.cutoutLeaves;
		for (int left = visible; left != 0; left &= left - 1) {
			int face = Integer.numberOfTrailingZeros(left);
			for (MeshPart.Quad quad : part.faces[face]) {
				if (smooth) {
					this.lightSmooth(quad);
				} else {
					this.lightFlat(quad, face);
				}
				if (quad.tintIndex != -1) {
					this.applyTint(quad.tintIndex);
				}
				if (quad.emission != 0) {
					for (int i = 0; i < 4; i++) {
						this.lights[i] = LightCoordsUtil.lightCoordsWithEmission(this.lights[i], quad.emission);
					}
				}
				TerrainQuadWriter.write(this.buffer(opaque ? ChunkSectionLayer.SOLID : quad.layer),
					x, y, z, quad.positions, quad.uvs, this.colors, this.lights);
			}
		}
	}

	private BufferBuilder buffer(ChunkSectionLayer layer) {
		BufferBuilder buffer = this.buffers[layer.ordinal()];
		if (buffer == null) {
			this.buffers[layer.ordinal()] = buffer = this.layers.gauntlet$layer(this.started, this.builders, layer);
		}
		return buffer;
	}

	private boolean litFromFront(MeshPart.Quad quad) {
		return quad.placement == MeshPart.Quad.ON_FACE
			|| quad.placement == MeshPart.Quad.INSET && this.mesh.state.isCollisionShapeFullBlock(this.region, this.pos);
	}

	private void lightFlat(MeshPart.Quad quad, int culledFace) {
		int cell = this.cell;
		if (culledFace != MeshPart.UNCULLED) {
			cell += LightGrid.STEP[culledFace];
		} else if (this.litFromFront(quad)) {
			cell += LightGrid.STEP[quad.face];
		}
		BlockState state = this.mesh.state;
		int light;
		if (state.emissiveRendering()) {
			light = LightCoordsUtil.FULL_BRIGHT;
		} else {
			light = LightGrid.spaceLight(this.grid.get(cell));
			int emission = state.getLightEmission();
			if (LightCoordsUtil.block(light) < emission) {
				light = LightCoordsUtil.withBlock(light, emission);
			}
		}
		Arrays.fill(this.lights, light);
		Arrays.fill(this.colors, ARGB.gray(quad.shade ? this.faceShade[quad.face] : this.flatShade));
	}

	private void lightSmooth(MeshPart.Quad quad) {
		boolean front = this.litFromFront(quad);
		int key = front ? quad.face : quad.face + 6;
		FaceLight face = this.faceLights[key];
		if ((this.litFaces & 1 << key) == 0) {
			this.litFaces |= 1 << key;
			this.sample(face, quad.face, front);
		}
		float shade = quad.shade ? this.faceShade[quad.face] : this.flatShade;
		int[] vertices = tables.vertices[quad.face];
		float[] weights = quad.weights;
		if (weights == null) {
			for (int i = 0; i < 4; i++) {
				this.colors[vertices[i]] = scaled(face.gray[i], shade);
				this.lights[vertices[i]] = face.light[i];
			}
			return;
		}
		float s0 = face.shade[0], s1 = face.shade[1], s2 = face.shade[2], s3 = face.shade[3];
		int l0 = face.light[0], l1 = face.light[1], l2 = face.light[2], l3 = face.light[3];
		for (int i = 0, w = 0; i < 4; i++, w += 4) {
			float w0 = weights[w], w1 = weights[w + 1], w2 = weights[w + 2], w3 = weights[w + 3];
			this.colors[vertices[i]] = scaled(this.gray(Math.clamp(s0 * w0 + s1 * w1 + s2 * w2 + s3 * w3, 0.0F, 1.0F)), shade);
			this.lights[vertices[i]] = LightCoordsUtil.smoothWeightedBlend(l0, l1, l2, l3, w0, w1, w2, w3);
		}
	}

	private int gray(float brightness) {
		int gray = Mth.floor(brightness * 255.0F) & 0xFF;
		int[] contrast = this.contrast;
		return contrast == null ? gray : contrast[gray];
	}

	private static int scaled(int gray, float shade) {
		return 0xFF000000 | Math.clamp((int) (gray * shade), 0, 255) * 0x010101;
	}

	/** Reads the eight blocks around the space in front of a face and averages them into its corners. */
	private void sample(FaceLight out, int face, boolean front) {
		LightGrid grid = this.grid;
		int step = LightGrid.STEP[face];
		int base = front ? this.cell + step : this.cell;
		int[] edges = tables.corners[face];
		int e0 = LightGrid.STEP[edges[0]], e1 = LightGrid.STEP[edges[1]], e2 = LightGrid.STEP[edges[2]], e3 = LightGrid.STEP[edges[3]];
		int c0 = grid.get(base + e0), c1 = grid.get(base + e1), c2 = grid.get(base + e2), c3 = grid.get(base + e3);
		int clear0, clear1, clear2, clear3, blocked1;
		if (this.corrected) {
			clear0 = c0;
			clear1 = c1;
			clear2 = c2;
			clear3 = c3;
			blocked1 = c1;
		} else {
			clear0 = grid.get(base + e0 + step);
			clear1 = grid.get(base + e1 + step);
			clear2 = grid.get(base + e2 + step);
			clear3 = grid.get(base + e3 + step);
			blocked1 = c0;
		}
		int c02 = ((clear0 | clear2) & LightGrid.CLEAR) != 0 ? grid.get(base + e0 + e2) : c0;
		int c03 = ((clear0 | clear3) & LightGrid.CLEAR) != 0 ? grid.get(base + e0 + e3) : c0;
		int c12 = ((clear1 | clear2) & LightGrid.CLEAR) != 0 ? grid.get(base + e1 + e2) : blocked1;
		int c13 = ((clear1 | clear3) & LightGrid.CLEAR) != 0 ? grid.get(base + e1 + e3) : blocked1;
		int own = grid.get(this.cell);
		int next = grid.get(this.cell + step);
		int center = LightGrid.light(front || (next & LightGrid.SOLID) == 0 ? next : own);

		float s0 = grid.shade(c0), s1 = grid.shade(c1), s2 = grid.shade(c2), s3 = grid.shade(c3);
		float sc = grid.shade(front ? next : own);
		out.shade[0] = (s3 + s0 + grid.shade(c03) + sc) * 0.25F;
		out.shade[1] = (s2 + s0 + grid.shade(c02) + sc) * 0.25F;
		out.shade[2] = (s2 + s1 + grid.shade(c12) + sc) * 0.25F;
		out.shade[3] = (s3 + s1 + grid.shade(c13) + sc) * 0.25F;
		int l0 = LightGrid.light(c0), l1 = LightGrid.light(c1), l2 = LightGrid.light(c2), l3 = LightGrid.light(c3);
		out.light[0] = LightCoordsUtil.smoothBlend(l3, l0, LightGrid.light(c03), center);
		out.light[1] = LightCoordsUtil.smoothBlend(l2, l0, LightGrid.light(c02), center);
		out.light[2] = LightCoordsUtil.smoothBlend(l2, l1, LightGrid.light(c12), center);
		out.light[3] = LightCoordsUtil.smoothBlend(l3, l1, LightGrid.light(c13), center);
		for (int i = 0; i < 4; i++) {
			out.gray[i] = this.gray(out.shade[i]);
		}
	}

	private void applyTint(int index) {
		if (this.tintIndex != index) {
			this.tintIndex = index;
			List<BlockTintSource> sources = this.mesh.tints;
			BlockTintSource source = index < sources.size() ? sources.get(index) : null;
			this.tint = source == null ? -1 : source.colorInWorld(this.mesh.state, this.region, this.pos);
		}
		int tint = this.tint;
		if (tint == -1) {
			return;
		}
		for (int i = 0; i < 4; i++) {
			this.colors[i] = ARGB.multiply(this.colors[i], tint);
		}
	}
}
