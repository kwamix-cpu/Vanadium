package com.vanadium.mixin.client.particle;

import com.vanadium.render.culling.FastParticleMove;
import com.vanadium.render.culling.ParticleMoveAccess;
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
@Mixin(value = Particle.class, priority = 500)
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

	@Unique private double vanadium$minX;
	@Unique private double vanadium$minY;
	@Unique private double vanadium$minZ;
	@Unique private double vanadium$maxX;
	@Unique private double vanadium$maxY;
	@Unique private double vanadium$maxZ;
	@Unique private boolean vanadium$bbSync;
	@Unique private boolean vanadium$bbDirty;

	/**
	 * @author Vanadium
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
		this.vanadium$minX = x - (double) halfW;
		this.vanadium$minY = y;
		this.vanadium$minZ = z - (double) halfW;
		this.vanadium$maxX = x + (double) halfW;
		this.vanadium$maxY = y + (double) h;
		this.vanadium$maxZ = z + (double) halfW;
		this.vanadium$bbSync = true;
		this.vanadium$bbDirty = true;
	}

	/**
	 * @author Vanadium
	 * @reason Resizes primitive bounds bit-identically to vanilla without allocating an {@code AABB}.
	 */
	@Overwrite
	protected void setSize(float width, float height) {
		if (width != this.bbWidth || height != this.bbHeight) {
			this.bbWidth = width;
			this.bbHeight = height;
			vanadium$ensureBoxSynced();
			double newMinX = (this.vanadium$minX + this.vanadium$maxX - (double) width) / 2.0;
			double newMinZ = (this.vanadium$minZ + this.vanadium$maxZ - (double) width) / 2.0;
			this.vanadium$minX = newMinX;
			this.vanadium$minZ = newMinZ;
			this.vanadium$maxX = newMinX + (double) this.bbWidth;
			this.vanadium$maxY = this.vanadium$minY + (double) this.bbHeight;
			this.vanadium$maxZ = newMinZ + (double) this.bbWidth;
			this.vanadium$bbDirty = true;
		}
	}

	/**
	 * @author Vanadium
	 * @reason Materializes {@code bb} lazily from the primitive bounds only when requested.
	 */
	@Overwrite
	public AABB getBoundingBox() {
		if (this.vanadium$bbDirty) {
			this.bb = new AABB(
				this.vanadium$minX, this.vanadium$minY, this.vanadium$minZ,
				this.vanadium$maxX, this.vanadium$maxY, this.vanadium$maxZ
			);
			this.vanadium$bbDirty = false;
		}
		return this.bb;
	}

	/**
	 * @author Vanadium
	 * @reason Keeps primitive bounds synchronized when vanilla or a mod installs a custom {@code AABB}.
	 */
	@Overwrite
	public void setBoundingBox(AABB bb) {
		this.bb = bb;
		this.vanadium$minX = bb.minX;
		this.vanadium$minY = bb.minY;
		this.vanadium$minZ = bb.minZ;
		this.vanadium$maxX = bb.maxX;
		this.vanadium$maxY = bb.maxY;
		this.vanadium$maxZ = bb.maxZ;
		this.vanadium$bbSync = true;
		this.vanadium$bbDirty = false;
	}

	/**
	 * @author Vanadium
	 * @reason Computes {@code (x, y, z)} directly from primitive bounds without materializing {@code bb}.
	 */
	@Overwrite
	protected void setLocationFromBoundingbox() {
		vanadium$ensureBoxSynced();
		this.x = (this.vanadium$minX + this.vanadium$maxX) / 2.0;
		this.y = this.vanadium$minY;
		this.z = (this.vanadium$minZ + this.vanadium$maxZ) / 2.0;
	}

	/**
	 * @author Vanadium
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
			vanadium$shiftBoundingBox(xa, ya, za);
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
	public void vanadium$ensureBoxSynced() {
		if (!this.vanadium$bbSync) {
			AABB box = this.bb;
			this.vanadium$minX = box.minX;
			this.vanadium$minY = box.minY;
			this.vanadium$minZ = box.minZ;
			this.vanadium$maxX = box.maxX;
			this.vanadium$maxY = box.maxY;
			this.vanadium$maxZ = box.maxZ;
			this.vanadium$bbSync = true;
		}
	}

	@Override
	public void vanadium$shiftBoundingBox(double dx, double dy, double dz) {
		vanadium$ensureBoxSynced();
		this.vanadium$minX += dx;
		this.vanadium$minY += dy;
		this.vanadium$minZ += dz;
		this.vanadium$maxX += dx;
		this.vanadium$maxY += dy;
		this.vanadium$maxZ += dz;
		this.vanadium$bbDirty = true;
		this.x = (this.vanadium$minX + this.vanadium$maxX) / 2.0;
		this.y = this.vanadium$minY;
		this.z = (this.vanadium$minZ + this.vanadium$maxZ) / 2.0;
	}

	@Override public ClientLevel vanadium$moveLevel() { return this.level; }
	@Override public boolean vanadium$hasPhysics() { return this.hasPhysics; }
	@Override public boolean vanadium$stoppedByCollision() { return this.stoppedByCollision; }
	@Override public void vanadium$setStoppedByCollision(boolean stopped) { this.stoppedByCollision = stopped; }
	@Override public void vanadium$setOnGround(boolean onGround) { this.onGround = onGround; }
	@Override public void vanadium$zeroXd() { this.xd = 0.0; }
	@Override public void vanadium$zeroZd() { this.zd = 0.0; }
	@Override public AABB vanadium$getBoundingBox() { return this.getBoundingBox(); }
	@Override public void vanadium$setBoundingBox(AABB bb) { this.setBoundingBox(bb); }
	@Override public void vanadium$setLocationFromBoundingbox() { this.setLocationFromBoundingbox(); }
	@Override public double vanadium$minX() { return this.vanadium$minX; }
	@Override public double vanadium$minY() { return this.vanadium$minY; }
	@Override public double vanadium$minZ() { return this.vanadium$minZ; }
	@Override public double vanadium$maxX() { return this.vanadium$maxX; }
	@Override public double vanadium$maxY() { return this.vanadium$maxY; }
	@Override public double vanadium$maxZ() { return this.vanadium$maxZ; }
}
