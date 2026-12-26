package com.vanadium.render.terrain;

import net.minecraft.client.renderer.block.BlockModelLighter;
import net.minecraft.core.Direction;

import java.lang.reflect.Field;

/**
 * Smooth-lighting layout of the six faces, read from Minecraft's own private tables at startup
 * rather than copied, so a game update that changes them cannot leave this mod out of step.
 */
final class AoTables {
	/** Four edge directions per face, as {@link Direction} ordinals. */
	final int[][] corners = new int[6][4];
	/** Which vertex each lit corner belongs to. */
	final int[][] vertices = new int[6][4];
	/** Whether quads smaller than the face blend its corners. */
	final boolean[] weighted = new boolean[6];
	/** Face, vertex, then eight indices into the quad's extents. */
	private final int[][][] sizes = new int[6][4][8];

	private AoTables() {}

	static AoTables read() throws ReflectiveOperationException {
		AoTables tables = new AoTables();
		String owner = BlockModelLighter.class.getName();
		Object[] faces = Class.forName(owner + "$AdjacencyInfo").getEnumConstants();
		Object[] remaps = Class.forName(owner + "$AmbientVertexRemap").getEnumConstants();
		if (faces.length != 6 || remaps.length != 6) {
			throw new IllegalStateException("Unexpected smooth lighting tables");
		}
		for (Direction direction : Direction.values()) {
			int d = direction.ordinal();
			Object face = named(faces, direction);
			Object remap = named(remaps, direction);
			Direction[] corners = (Direction[]) get(face, "corners");
			tables.weighted[d] = (boolean) get(face, "doNonCubicWeight");
			for (int i = 0; i < 4; i++) {
				tables.corners[d][i] = corners[i].ordinal();
				tables.vertices[d][i] = (int) get(remap, "vert" + i);
				Object[] sizes = (Object[]) get(face, "vert" + i + "Weights");
				for (int s = 0; s < 8; s++) {
					tables.sizes[d][i][s] = (int) get(sizes[s], "index");
				}
			}
		}
		return tables;
	}

	/** Sixteen weights: for each of the four remapped vertices, the share of each lit corner. */
	float[] weights(int face, float[] extents) {
		float[] weights = new float[16];
		for (int v = 0; v < 4; v++) {
			int[] size = this.sizes[face][v];
			for (int c = 0; c < 4; c++) {
				weights[v * 4 + c] = extents[size[c * 2]] * extents[size[c * 2 + 1]];
			}
		}
		return weights;
	}

	private static Object named(Object[] constants, Direction direction) {
		for (Object constant : constants) {
			if (((Enum<?>) constant).name().equals(direction.name())) {
				return constant;
			}
		}
		throw new IllegalStateException("No smooth lighting table for " + direction);
	}

	private static Object get(Object owner, String name) throws ReflectiveOperationException {
		Field field = owner.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field.get(owner);
	}
}
