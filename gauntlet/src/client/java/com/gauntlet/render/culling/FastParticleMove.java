package com.gauntlet.render.culling;

import com.gauntlet.GauntletCommon;
import com.gauntlet.engine.common.FastCubeCollision;
import net.minecraft.client.multiplayer.ClientLevel;

/**
 * Static zero-allocation collision helper for {@code ParticleMoveFastMixin}. Operates directly on
 * the particle's lazy primitive bounding-box coordinates so moving particles never allocate
 * {@code AABB} or {@code Vec3} objects across ticks.
 */
public final class FastParticleMove {
	private FastParticleMove() {}

	public static boolean tryMove(ParticleMoveAccess p, double dx, double dy, double dz, double maxVelSq) {
		if (p.gauntlet$stoppedByCollision() || !p.gauntlet$hasPhysics() || !GauntletCommon.config().engineFastCollisions) {
			return false;
		}
		if (dx == 0.0 && dy == 0.0 && dz == 0.0) {
			return false;
		}
		if (dx * dx + dy * dy + dz * dz >= maxVelSq) {
			return false;
		}
		ClientLevel lvl = p.gauntlet$moveLevel();
		if (lvl == null) {
			return false;
		}
		p.gauntlet$ensureBoxSynced();
		double[] out = FastCubeCollision.scratchOut();
		if (!FastCubeCollision.tryCollide(
				lvl, null,
				p.gauntlet$minX(), p.gauntlet$minY(), p.gauntlet$minZ(),
				p.gauntlet$maxX(), p.gauntlet$maxY(), p.gauntlet$maxZ(),
				dx, dy, dz, out)) {
			return false;
		}

		double rx = out[0];
		double ry = out[1];
		double rz = out[2];
		if (rx != 0.0 || ry != 0.0 || rz != 0.0) {
			p.gauntlet$shiftBoundingBox(rx, ry, rz);
		}
		if (Math.abs(dy) >= 9.999999747378752E-6 && Math.abs(ry) < 9.999999747378752E-6) {
			p.gauntlet$setStoppedByCollision(true);
		}
		p.gauntlet$setOnGround(dy != ry && dy < 0.0);
		if (dx != rx) {
			p.gauntlet$zeroXd();
		}
		if (dz != rz) {
			p.gauntlet$zeroZd();
		}
		return true;
	}
}
