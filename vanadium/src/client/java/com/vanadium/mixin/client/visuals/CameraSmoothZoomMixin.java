package com.vanadium.mixin.client.visuals;

import com.vanadium.VanadiumCommon;
import com.vanadium.core.visuals.CameraZoomSmoothing;
import com.vanadium.render.pacing.VanadiumPacerRuntime;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Smoothly eases the third-person camera back out after brushing past walls, trees, or narrow
 * doorways while always snapping inward immediately on collision so the camera never clips.
 */
@Mixin(Camera.class)
public abstract class CameraSmoothZoomMixin {
	@Shadow private Level level;
	@Shadow private Entity entity;
	@Shadow private Vec3 position;
	@Shadow private boolean detached;

	@Unique private float vanadium$smoothedZoom = -1.0f;
	@Unique private float vanadium$lastDesiredZoom = -1.0f;
	@Unique private long vanadium$lastZoomNs;
	@Unique private int vanadium$lastEntityId = Integer.MIN_VALUE;
	@Unique private int vanadium$lastLevelId;
	@Unique private CameraType vanadium$lastCameraType;
	@Unique private double vanadium$lastX;
	@Unique private double vanadium$lastY;
	@Unique private double vanadium$lastZ;

	@Inject(method = "alignWithEntity", at = @At("RETURN"))
	private void vanadium$resetWhenFirstPerson(CallbackInfo ci) {
		if (!this.detached) {
			this.vanadium$smoothedZoom = -1.0f;
		}
	}

	@WrapOperation(
		method = "alignWithEntity",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getMaxZoom(F)F")
	)
	private float vanadium$smoothZoomOut(Camera instance, float desiredDistance, Operation<Float> original) {
		float clipped = original.call(instance, desiredDistance);
		// With a clear view and no pending recovery, skip the clock and pose bookkeeping.
		// The first blocked frame will establish the new recovery origin at the clipped distance.
		if (clipped == desiredDistance && (this.vanadium$smoothedZoom < 0f || this.vanadium$smoothedZoom == clipped)) {
			this.vanadium$smoothedZoom = -1f;
			return clipped;
		}
		if (!VanadiumCommon.config().visualSmoothThirdPersonCamera) {
			this.vanadium$smoothedZoom = -1.0f;
			return clipped;
		}
		long nowNs = VanadiumPacerRuntime.visualClockNs(System.nanoTime());
		Minecraft minecraft = Minecraft.getInstance();
		CameraType camType = minecraft.options.getCameraType();
		int entityId = this.entity != null ? this.entity.getId() : Integer.MIN_VALUE;
		int levelId = System.identityHashCode(this.level);
		Vec3 pos = this.position;
		double px = pos != null ? pos.x : 0.0;
		double py = pos != null ? pos.y : 0.0;
		double pz = pos != null ? pos.z : 0.0;

		boolean reset = this.vanadium$smoothedZoom < 0.0f
			|| camType != this.vanadium$lastCameraType
			|| entityId != this.vanadium$lastEntityId
			|| levelId != this.vanadium$lastLevelId
			|| Math.abs(desiredDistance - this.vanadium$lastDesiredZoom) > 0.01f;
		if (!reset) {
			double dx = px - this.vanadium$lastX;
			double dy = py - this.vanadium$lastY;
			double dz = pz - this.vanadium$lastZ;
			if (dx * dx + dy * dy + dz * dz > CameraZoomSmoothing.MAX_TELEPORT_DIST_SQ) {
				reset = true;
			}
		}

		float result;
		if (reset) {
			result = clipped;
		} else {
			long elapsedNs = nowNs - this.vanadium$lastZoomNs;
			boolean paused = minecraft.isPaused();
			float dtSec = !paused && elapsedNs > 0L ? elapsedNs * 1.0e-9f : 0.0f;
			result = CameraZoomSmoothing.step(this.vanadium$smoothedZoom, clipped, dtSec);
		}
		this.vanadium$smoothedZoom = result;
		this.vanadium$lastDesiredZoom = desiredDistance;
		this.vanadium$lastZoomNs = nowNs;
		this.vanadium$lastEntityId = entityId;
		this.vanadium$lastLevelId = levelId;
		this.vanadium$lastCameraType = camType;
		this.vanadium$lastX = px;
		this.vanadium$lastY = py;
		this.vanadium$lastZ = pz;
		return result;
	}
}
