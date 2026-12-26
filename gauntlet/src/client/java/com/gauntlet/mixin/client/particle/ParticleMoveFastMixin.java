package com.gauntlet.mixin.client.particle;

import com.gauntlet.render.culling.FastParticleMove;
import com.gauntlet.render.culling.ParticleMoveAccess;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Zero-allocation lazy primitive bounding box and full-cube + air/fluid collision fast path for
 * {@link Particle}.
 *
 * <p>Stores particle bounds in six primitive doubles and materializes {@link #bb} lazily only if a
 * caller invokes {@link #getBoundingBox()}, eliminating per-spawn ({@link #setPos}/{@link #setSize})
 * and per-tick ({@link #move}) {@code AABB} churn (~9.2+ MB / 6 s in {@code dense_world_crowd})
 * while keeping {@code getBoundingBox()} and {@code setBoundingBox(AABB)} bit-exact for vanilla
 * and third-party mods.
 */
@Mixin(Particle.class)
abstract class ParticleMoveFastMixin implements ParticleMoveAccess {
	@Shadow @Final private static double MAXIMUM_COLLISION_VELOCITY_SQUARED;
	@Shadow @Final protected ClientLevel level;
	@Shadow protected double x;
	@Shadow protected double y;
	@Shadow protected double z;
	@Shadow private AABB bb;
	@Shadow protected float bbWidth;
	@Shadow protected float bbHeight;
	@Shadow protected boolean hasPhysics;
	@Shadow private boolean stoppedByCollision;
	@Shadow protected boolean onGround;
	@Shadow protected double xd;
	@Shadow protected double zd;

	@Unique private double gauntlet$minX;
	@Unique private double gauntlet$minY;
	@Unique private double gauntlet$minZ;
	@Unique private double gauntlet$maxX;
	@Unique private double gauntlet$maxY;
	@Unique private double gauntlet$maxZ;
	@Unique private boolean gauntlet$bbSync;
	@Unique private boolean gauntlet$bbDirty;

	/**
	 * @author Gauntlet
	 * @reason Updates primitive bounds directly without allocating an {@code AABB} on every
	 *         particle spawn or teleport.
	 */
	@Overwrite
	public void setPos(double x, double y, double z) {
		this.x = x;
		this.y = y;
		this.z = z;
		float halfW = this.bbWidth / 2.0F;
		float h = this.bbHeight;
		this.gauntlet$minX = x - (double) halfW;
		this.gauntlet$minY = y;
		this.gauntlet$minZ = z - (double) halfW;
		this.gauntlet$maxX = x + (double) halfW;
		this.gauntlet$maxY = y + (double) h;
		this.gauntlet$maxZ = z + (double) halfW;
		this.gauntlet$bbSync = true;
		this.gauntlet$bbDirty = true;
	}

	/**
	 * @author Gauntlet
	 * @reason Resizes primitive bounds bit-identically to vanilla without allocating an {@code AABB}.
	 */
	@Overwrite
	protected void setSize(float width, float height) {
		if (width != this.bbWidth || height != this.bbHeight) {
			this.bbWidth = width;
			this.bbHeight = height;
			gauntlet$ensureBoxSynced();
			double newMinX = (this.gauntlet$minX + this.gauntlet$maxX - (double) width) / 2.0;
			double newMinZ = (this.gauntlet$minZ + this.gauntlet$maxZ - (double) width) / 2.0;
			this.gauntlet$minX = newMinX;
			this.gauntlet$minZ = newMinZ;
			this.gauntlet$maxX = newMinX + (double) this.bbWidth;
			this.gauntlet$maxY = this.gauntlet$minY + (double) this.bbHeight;
			this.gauntlet$maxZ = newMinZ + (double) this.bbWidth;
			this.gauntlet$bbDirty = true;
		}
	}

	/**
	 * @author Gauntlet
	 * @reason Materializes {@code bb} lazily from the primitive bounds only when requested.
	 */
	@Overwrite
	public AABB getBoundingBox() {
		if (this.gauntlet$bbDirty) {
			this.bb = new AABB(
				this.gauntlet$minX, this.gauntlet$minY, this.gauntlet$minZ,
				this.gauntlet$maxX, this.gauntlet$maxY, this.gauntlet$maxZ
			);
			this.gauntlet$bbDirty = false;
		}
		return this.bb;
	}

	/**
	 * @author Gauntlet
	 * @reason Keeps primitive bounds synchronized when vanilla or a mod installs a custom {@code AABB}.
	 */
	@Overwrite
	public void setBoundingBox(AABB bb) {
		this.bb = bb;
		this.gauntlet$minX = bb.minX;
		this.gauntlet$minY = bb.minY;
		this.gauntlet$minZ = bb.minZ;
		this.gauntlet$maxX = bb.maxX;
		this.gauntlet$maxY = bb.maxY;
		this.gauntlet$maxZ = bb.maxZ;
		this.gauntlet$bbSync = true;
		this.gauntlet$bbDirty = false;
	}

	/**
	 * @author Gauntlet
	 * @reason Computes {@code (x, y, z)} directly from primitive bounds without materializing {@code bb}.
	 */
	@Overwrite
	protected void setLocationFromBoundingbox() {
		gauntlet$ensureBoxSynced();
		this.x = (this.gauntlet$minX + this.gauntlet$maxX) / 2.0;
		this.y = this.gauntlet$minY;
		this.z = (this.gauntlet$minZ + this.gauntlet$maxZ) / 2.0;
	}

	/**
	 * @author Gauntlet
	 * @reason Zero-alloc fast collision path with exact vanilla fallback, removing per-call
	 *         {@code CallbackInfo} and {@code AABB} allocations on every particle tick.
	 */
	@Overwrite
	public void move(double xa, double ya, double za) {
		if (FastParticleMove.tryMove(this, xa, ya, za, MAXIMUM_COLLISION_VELOCITY_SQUARED)) {
			return;
		}
		if (this.stoppedByCollision) {
			return;
		}
		double origXa = xa;
		double origYa = ya;
		double origZa = za;
		if (this.hasPhysics && (xa != 0.0 || ya != 0.0 || za != 0.0)
				&& xa * xa + ya * ya + za * za < MAXIMUM_COLLISION_VELOCITY_SQUARED) {
			Vec3 moved = Entity.collideBoundingBox(
				CollisionContext.positionContext(this.y),
				new Vec3(xa, ya, za),
				this.getBoundingBox(),
				this.level,
				List.of()
			);
			xa = moved.x;
			ya = moved.y;
			za = moved.z;
		}
		if (xa != 0.0 || ya != 0.0 || za != 0.0) {
			gauntlet$shiftBoundingBox(xa, ya, za);
		}
		if (Math.abs(origYa) >= 1.0E-5F && Math.abs(ya) < 1.0E-5F) {
			this.stoppedByCollision = true;
		}
		this.onGround = origYa != ya && origYa < 0.0;
		if (origXa != xa) {
			this.xd = 0.0;
		}
		if (origZa != za) {
			this.zd = 0.0;
		}
	}

	@Override
	public void gauntlet$ensureBoxSynced() {
		if (!this.gauntlet$bbSync) {
			AABB box = this.bb;
			this.gauntlet$minX = box.minX;
			this.gauntlet$minY = box.minY;
			this.gauntlet$minZ = box.minZ;
			this.gauntlet$maxX = box.maxX;
			this.gauntlet$maxY = box.maxY;
			this.gauntlet$maxZ = box.maxZ;
			this.gauntlet$bbSync = true;
		}
	}

	@Override
	public void gauntlet$shiftBoundingBox(double dx, double dy, double dz) {
		gauntlet$ensureBoxSynced();
		this.gauntlet$minX += dx;
		this.gauntlet$minY += dy;
		this.gauntlet$minZ += dz;
		this.gauntlet$maxX += dx;
		this.gauntlet$maxY += dy;
		this.gauntlet$maxZ += dz;
		this.gauntlet$bbDirty = true;
		this.x = (this.gauntlet$minX + this.gauntlet$maxX) / 2.0;
		this.y = this.gauntlet$minY;
		this.z = (this.gauntlet$minZ + this.gauntlet$maxZ) / 2.0;
	}

	@Override public ClientLevel gauntlet$moveLevel() { return this.level; }
	@Override public boolean gauntlet$hasPhysics() { return this.hasPhysics; }
	@Override public boolean gauntlet$stoppedByCollision() { return this.stoppedByCollision; }
	@Override public void gauntlet$setStoppedByCollision(boolean stopped) { this.stoppedByCollision = stopped; }
	@Override public void gauntlet$setOnGround(boolean onGround) { this.onGround = onGround; }
	@Override public void gauntlet$zeroXd() { this.xd = 0.0; }
	@Override public void gauntlet$zeroZd() { this.zd = 0.0; }
	@Override public AABB gauntlet$getBoundingBox() { return this.getBoundingBox(); }
	@Override public void gauntlet$setBoundingBox(AABB bb) { this.setBoundingBox(bb); }
	@Override public void gauntlet$setLocationFromBoundingbox() { this.setLocationFromBoundingbox(); }
	@Override public double gauntlet$minX() { return this.gauntlet$minX; }
	@Override public double gauntlet$minY() { return this.gauntlet$minY; }
	@Override public double gauntlet$minZ() { return this.gauntlet$minZ; }
	@Override public double gauntlet$maxX() { return this.gauntlet$maxX; }
	@Override public double gauntlet$maxY() { return this.gauntlet$maxY; }
	@Override public double gauntlet$maxZ() { return this.gauntlet$maxZ; }
}
