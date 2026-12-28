package com.vanadium.engine.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import com.vanadium.core.math.Degrees;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

class FastMathTest {
	/** The formula in MthCeilLog2Mixin, against the game's own method. Mixins do not apply in unit tests. */
	@Test
	void ceilLog2MatchesTheGame() {
		for (int i = -70_000; i < 70_000; i++) check(i);
		for (int bit = 0; bit < 32; bit++) for (int d = -2; d <= 2; d++) check((1 << bit) + d);
		var random = new Random(1);
		for (int i = 0; i < 200_000; i++) check(random.nextInt());
	}

	private static void check(int value) {
		assertEquals(Mth.ceillog2(value), 32 - Integer.numberOfLeadingZeros(value - 1) & 31, () -> "ceillog2(" + value + ")");
	}

	@Test
	void gaussianHasTheRightShape() {
		var gaussian = new ZigguratGaussian(RandomSource.create(42));
		int n = 4_000_000;
		double sum = 0, squares = 0, cubes = 0, fourths = 0;
		int one = 0, two = 0, three = 0, tail = 0;
		for (int i = 0; i < n; i++) {
			double x = gaussian.nextGaussian(), a = Math.abs(x);
			sum += x;
			squares += x * x;
			cubes += x * x * x;
			fourths += x * x * x * x;
			if (a < 1) one++;
			if (a < 2) two++;
			if (a < 3) three++;
			if (a > 3.7) tail++;
		}
		assertEquals(0, sum / n, 0.003);
		assertEquals(1, squares / n, 0.005);
		assertEquals(0, cubes / n, 0.01);
		assertEquals(3, fourths / n, 0.03);
		assertEquals(0.6826895, one / (double) n, 0.001);
		assertEquals(0.9544997, two / (double) n, 0.0005);
		assertEquals(0.9973002, three / (double) n, 0.0002);
		assertEquals(2.156e-4, tail / (double) n, 3e-5);
	}

	@Test
	void equalIdentifierStringsBecomeOneObject() {
		String first = new String("textures/entity/pig.png"), second = new String("textures/entity/pig.png");
		assertNotSame(first, second);
		String shared = IdentifierStrings.share(first);
		assertSame(shared, IdentifierStrings.share(second));
		for (int i = 0; i < 100_000; i++) assertEquals("p" + i, IdentifierStrings.share("p" + i));
		assertTrue(first.equals(IdentifierStrings.share(second)));
	}

	@Test
	void wrappedDegreesKeepEveryBit() {
		for (long bits = 0; bits <= 0xFFFFFFFFL; bits += 997) {
			float angle = Float.intBitsToFloat((int) bits);
			assertEquals(Float.floatToIntBits(Mth.wrapDegrees(angle)), Float.floatToIntBits(Degrees.wrap(angle)), () -> "angle " + angle);
		}
		for (float angle : new float[] {-0.0F, 180, -180, 360, -360, 540, -540, 720, -720, Math.nextUp(360F), Math.nextDown(-360F)}) {
			assertEquals(Float.floatToIntBits(Mth.wrapDegrees(angle)), Float.floatToIntBits(Degrees.wrap(angle)), () -> "angle " + angle);
		}
	}
}
