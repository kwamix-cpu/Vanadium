package com.gauntlet.render.culling;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.AABB;

/** Duck interface on {@code Particle} allowing {@link FastParticleMove} to stay static and inlineable. */
public interface ParticleMoveAccess {
	ClientLevel gauntlet$moveLevel();
	boolean gauntlet$hasPhysics();
	boolean gauntlet$stoppedByCollision();
	void gauntlet$setStoppedByCollision(boolean stopped);
	void gauntlet$setOnGround(boolean onGround);
	void gauntlet$zeroXd();
	void gauntlet$zeroZd();
	AABB gauntlet$getBoundingBox();
	void gauntlet$setBoundingBox(AABB bb);
	void gauntlet$setLocationFromBoundingbox();
	void gauntlet$ensureBoxSynced();
	double gauntlet$minX();
	double gauntlet$minY();
	double gauntlet$minZ();
	double gauntlet$maxX();
	double gauntlet$maxY();
	double gauntlet$maxZ();
	void gauntlet$shiftBoundingBox(double dx, double dy, double dz);
}
