package com.vanadium.render.culling;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.AABB;

/** Duck interface on {@code Particle} allowing {@link FastParticleMove} to stay static and inlineable. */
public interface ParticleMoveAccess {
	ClientLevel vanadium$moveLevel();
	boolean vanadium$hasPhysics();
	boolean vanadium$stoppedByCollision();
	void vanadium$setStoppedByCollision(boolean stopped);
	void vanadium$setOnGround(boolean onGround);
	void vanadium$zeroXd();
	void vanadium$zeroZd();
	AABB vanadium$getBoundingBox();
	void vanadium$setBoundingBox(AABB bb);
	void vanadium$setLocationFromBoundingbox();
	void vanadium$ensureBoxSynced();
	double vanadium$minX();
	double vanadium$minY();
	double vanadium$minZ();
	double vanadium$maxX();
	double vanadium$maxY();
	double vanadium$maxZ();
	void vanadium$shiftBoundingBox(double dx, double dy, double dz);
}
