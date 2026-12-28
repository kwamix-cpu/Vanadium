package com.vanadium.core.math;

/** Angles without the slow remainder instruction. */
public final class Degrees {
	private Degrees() {}

	/** The same bits as {@code angle % 360} moved into [-180, 180), for every float. */
	public static float wrap(float angle) {
		float turned = angle;
		if (!(Math.abs(angle) < 360.0F)) {
			// One turn off is exact, so only angles further out need the remainder.
			if (angle > 360.0F && angle < 720.0F) turned = angle - 360.0F;
			else if (angle < -360.0F && angle > -720.0F) turned = angle + 360.0F;
			else turned = angle % 360.0F;
		}
		if (turned >= 180.0F) turned -= 360.0F;
		if (turned < -180.0F) turned += 360.0F;
		return turned;
	}
}
