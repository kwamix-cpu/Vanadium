package com.vanadium.render.terrain;

import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import net.minecraft.core.Direction;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * A model part flattened once for {@link DirectBlockMesher}. Everything about a quad that does not
 * depend on where the block stands (shape class, corner weights, texture coordinates, layer) is
 * worked out here, so meshing a block is only lighting lookups and memory writes.
 */
public final class MeshPart {
	/** Implemented by {@link QuadCollection}, so the flattened part lives exactly as long as the model. */
	public interface Holder {
		@Nullable MeshPart vanadium$meshPart();

		void vanadium$meshPart(MeshPart part);
	}

	/** Index of the quads that are never hidden by a neighbour. The first six follow {@link Direction}. */
	static final int UNCULLED = 6;
	private static final Direction[] DIRECTIONS = Direction.values();
	private static final Quad[] NONE = new Quad[0];

	final Quad[][] faces = new Quad[7][];
	/** Bit per entry of {@link #faces} that has quads. */
	final int filled;
	final boolean tinted;

	private MeshPart(QuadCollection quads, AoTables tables) {
		int filled = 0;
		boolean tinted = false;
		for (int i = 0; i < 7; i++) {
			List<BakedQuad> source = quads.getQuads(i == UNCULLED ? null : DIRECTIONS[i]);
			Quad[] target = source.isEmpty() ? NONE : new Quad[source.size()];
			for (int q = 0; q < target.length; q++) {
				target[q] = new Quad(source.get(q), tables);
				tinted |= target[q].tintIndex != -1;
			}
			if (target.length != 0) {
				filled |= 1 << i;
			}
			this.faces[i] = target;
		}
		this.filled = filled;
		this.tinted = tinted;
	}

	/** Racing threads may both build a part. They build the same one, and all its fields are final. */
	static MeshPart of(QuadCollection quads, AoTables tables) {
		Holder holder = (Holder) quads;
		MeshPart part = holder.vanadium$meshPart();
		if (part == null) {
			part = new MeshPart(quads, tables);
			holder.vanadium$meshPart(part);
		}
		return part;
	}

	static final class Quad {
		private static final float MIN = 1.0E-4F;
		private static final float MAX = 0.9999F;
		/** The quad lies on the block's own face, so it is lit from the cell in front of it. */
		static final byte ON_FACE = 0;
		/** Parallel to a face but inset: lit from in front only if the block collides as a full cube. */
		static final byte INSET = 1;
		static final byte OFF_FACE = 2;

		/** x, y, z of each corner. */
		final float[] positions = new float[12];
		final long[] uvs = new long[4];
		final ChunkSectionLayer layer;
		final int tintIndex;
		/** Ordinal of the side whose brightness this quad takes. */
		final int shade;
		final int emission;
		final int face;
		final Direction direction;
		final byte placement;
		/** Share of each lit corner in each vertex, or null if the vertices are the corners. */
		final float @Nullable [] weights;

		Quad(BakedQuad quad, AoTables tables) {
			float minX = 32f, minY = 32f, minZ = 32f, maxX = -32f, maxY = -32f, maxZ = -32f;
			for (int i = 0; i < 4; i++) {
				Vector3fc p = quad.position(i);
				this.positions[i * 3] = p.x();
				this.positions[i * 3 + 1] = p.y();
				this.positions[i * 3 + 2] = p.z();
				this.uvs[i] = quad.packedUV(i);
				minX = Math.min(minX, p.x());
				minY = Math.min(minY, p.y());
				minZ = Math.min(minZ, p.z());
				maxX = Math.max(maxX, p.x());
				maxY = Math.max(maxY, p.y());
				maxZ = Math.max(maxZ, p.z());
			}
			BakedQuad.MaterialInfo material = quad.materialInfo();
			this.layer = material.layer();
			this.tintIndex = material.tintIndex();
			this.shade = BlockShade.side(quad).ordinal();
			this.emission = material.lightEmission();
			this.direction = quad.direction();
			this.face = this.direction.ordinal();

			boolean partial = switch (this.direction) {
				case DOWN, UP -> minX >= MIN || minZ >= MIN || maxX <= MAX || maxZ <= MAX;
				case NORTH, SOUTH -> minX >= MIN || minY >= MIN || maxX <= MAX || maxY <= MAX;
				case WEST, EAST -> minY >= MIN || minZ >= MIN || maxY <= MAX || maxZ <= MAX;
			};
			boolean flat = switch (this.direction) {
				case DOWN, UP -> minY == maxY;
				case NORTH, SOUTH -> minZ == maxZ;
				case WEST, EAST -> minX == maxX;
			};
			boolean edge = switch (this.direction) {
				case DOWN -> minY < MIN;
				case UP -> maxY > MAX;
				case NORTH -> minZ < MIN;
				case SOUTH -> maxZ > MAX;
				case WEST -> minX < MIN;
				case EAST -> maxX > MAX;
			};
			this.placement = !flat ? OFF_FACE : edge ? ON_FACE : INSET;
			this.weights = partial && tables.weighted[this.face]
				? tables.weights(this.face, new float[] {minY, maxY, minZ, maxZ, minX, maxX,
					1f - minY, 1f - maxY, 1f - minZ, 1f - maxZ, 1f - minX, 1f - maxX})
				: null;
		}
	}
}
