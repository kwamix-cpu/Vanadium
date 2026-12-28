package com.vanadium.core.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.IntBuffer;
import org.junit.jupiter.api.Test;

class IndirectCommandListDrawInfoTest {
	@Test
	void writesFirstIndexCountAndBaseVertexPerDraw() {
		IndirectCommandList commands = new IndirectCommandList(1);
		commands.add(36, 1, 12, 400, 0);
		commands.addQuadSpans(1000, new int[] {0, 2, 5, 6}, 2);
		IntBuffer out = IntBuffer.allocate(12);
		assertEquals(12, commands.writeDrawInfoTo(out, 3));
		assertEquals(0, out.position());
		assertArrayEquals(new int[] {0, 0, 0, 12, 36, 400, 0, 12, 1000, 0, 6, 1020}, out.array());
	}
}
