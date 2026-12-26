package com.vanadium.render.culling;

import com.vanadium.VanadiumCommon;
import com.vanadium.engine.common.FastCubeCollision;
import net.minecraft.client.multiplayer.ClientLevel;

/**
 * Static zero-allocation collision helper for {@code ParticleMoveFastMixin}. Operates directly on
 * the particle's lazy primitive bounding-box coordinates so moving particles never allocate
 * {@code AABB} or {@code Vec3} objects across ticks.
 */
public final class FastParticleMove {
	private FastParticleMove() {}

	public static boolean tryMove(ParticleMoveAccess p, double dx, double dy, double dz, double maxVelSq) {
		if (p.vanadium$stoppedByCollision() || !p.vanadium$hasPhysics() || !VanadiumCommon.config().engineFastCollisions) {
			return false;
		}
		if (dx == 0.0 && dy == 0.0 && dz == 0.0) {
			return false;
		}
		if (dx * dx + dy * dy + dz * dz >= maxVelSq) {
			return false;
		}
		ClientLevel lvl = p.vanadium$moveLevel();
		if (lvl == null) {
			return false;
		}
		p.vanadium$ensureBoxSynced();
		double[] out = FastCubeCollision.scratchOut();
		if (!FastCubeCollision.tryCollide(
				lvl, null,
				p.vanadium$minX(), p.vanadium$minY(), p.vanadium$minZ(),
				p.vanadium$maxX(), p.vanadium$maxY(), p.vanadium$maxZ(),
				dx, dy, dz, out)) {
			return false;
		}

		double rx = out[0];
		double ry = out[1];
		double rz = out[2];
		if (rx != 0.0 || ry != 0.0 || rz != 0.0) {
			p.vanadium$shiftBoundingBox(rx, ry, rz);
		}
		if (Math.abs(dy) >= 9.999999747378752E-6 && Math.abs(ry) < 9.999999747378752E-6) {
			p.vanadium$setStoppedByCollision(true);
		}
		p.vanadium$setOnGround(dy != ry && dy < 0.0);
		if (dx != rx) {
			p.vanadium$zeroXd();
		}
		if (dz != rz) {
			p.vanadium$zeroZd();
		}
		return true;
	}
}
