package com.vanadium.render.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class MeshPartTest {
	/** An upward quad covering {@code min..max} in x and z. */
	private static BakedQuad up(float y, float min, float max) {
		return new BakedQuad(new Vector3f(min, y, min), new Vector3f(min, y, max), new Vector3f(max, y, max), new Vector3f(max, y, min),
			0L, 0L, 0L, 0L, Direction.UP, new BakedQuad.MaterialInfo(null, ChunkSectionLayer.SOLID, null, 2, true, 3));
	}

	@Test
	void readsTheGamesLightingTables() throws ReflectiveOperationException {
		AoTables tables = AoTables.read();
		for (Direction face : Direction.values()) {
			int[] corners = tables.corners[face.ordinal()].clone();
			for (int corner : corners) {
				assertEquals(false, Direction.values()[corner].getAxis() == face.getAxis(), "an edge direction points out of the face");
			}
			int[] vertices = tables.vertices[face.ordinal()].clone();
			java.util.Arrays.sort(vertices);
			assertArrayEquals(new int[] {0, 1, 2, 3}, vertices);
		}
	}

	@Test
	void fullFaceUsesItsCornersDirectly() throws ReflectiveOperationException {
		MeshPart.Quad quad = new MeshPart.Quad(up(1f, 0f, 1f), AoTables.read());
		assertNull(quad.weights);
		assertEquals(MeshPart.Quad.ON_FACE, quad.placement);
		assertEquals(2, quad.tintIndex);
		assertEquals(3, quad.emission);
	}

	@Test
	void smallerFaceSpreadsTheWholeWeight() throws ReflectiveOperationException {
		MeshPart.Quad quad = new MeshPart.Quad(up(0.5f, 0.25f, 0.75f), AoTables.read());
		assertEquals(MeshPart.Quad.INSET, quad.placement);
		assertNotNull(quad.weights);
		for (int vertex = 0; vertex < 4; vertex++) {
			float sum = 0;
			for (int corner = 0; corner < 4; corner++) sum += quad.weights[vertex * 4 + corner];
			assertEquals(1f, sum, 1e-6f);
		}
	}

	@Test
	void lightGridNeighboursAreOneStepApart() {
		for (Direction direction : Direction.values()) {
			assertEquals(LightGrid.index(3 + direction.getStepX(), 4 + direction.getStepY(), 5 + direction.getStepZ()),
				LightGrid.index(3, 4, 5) + LightGrid.STEP[direction.ordinal()]);
		}
		assertEquals(0, LightGrid.index(-2, -2, -2));
		assertEquals(LightGrid.SIZE * LightGrid.SIZE * LightGrid.SIZE - 1, LightGrid.index(17, 17, 17));
	}
}
