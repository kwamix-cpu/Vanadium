package com.gauntlet.mixin.client.visuals;

import com.gauntlet.GauntletCommon;
import com.gauntlet.core.visuals.CameraZoomSmoothing;
import com.gauntlet.render.pacing.GauntletPacerRuntime;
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

	@Unique private float gauntlet$smoothedZoom = -1.0f;
	@Unique private float gauntlet$lastDesiredZoom = -1.0f;
	@Unique private long gauntlet$lastZoomNs;
	@Unique private int gauntlet$lastEntityId = Integer.MIN_VALUE;
	@Unique private int gauntlet$lastLevelId;
	@Unique private CameraType gauntlet$lastCameraType;
	@Unique private double gauntlet$lastX;
	@Unique private double gauntlet$lastY;
	@Unique private double gauntlet$lastZ;

	@Inject(method = "alignWithEntity", at = @At("RETURN"))
	private void gauntlet$resetWhenFirstPerson(CallbackInfo ci) {
		if (!this.detached) {
			this.gauntlet$smoothedZoom = -1.0f;
		}
	}

	@WrapOperation(
		method = "alignWithEntity",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;getMaxZoom(F)F")
	)
	private float gauntlet$smoothZoomOut(Camera instance, float desiredDistance, Operation<Float> original) {
		float clipped = original.call(instance, desiredDistance);
		// With a clear view and no pending recovery, skip the clock and pose bookkeeping.
		// The first blocked frame will establish the new recovery origin at the clipped distance.
		if (clipped == desiredDistance && (this.gauntlet$smoothedZoom < 0f || this.gauntlet$smoothedZoom == clipped)) {
			this.gauntlet$smoothedZoom = -1f;
			return clipped;
		}
		if (!GauntletCommon.config().visualSmoothThirdPersonCamera) {
			this.gauntlet$smoothedZoom = -1.0f;
			return clipped;
		}
		long nowNs = GauntletPacerRuntime.visualClockNs(System.nanoTime());
		Minecraft minecraft = Minecraft.getInstance();
		CameraType camType = minecraft.options.getCameraType();
		int entityId = this.entity != null ? this.entity.getId() : Integer.MIN_VALUE;
		int levelId = System.identityHashCode(this.level);
		Vec3 pos = this.position;
		double px = pos != null ? pos.x : 0.0;
		double py = pos != null ? pos.y : 0.0;
		double pz = pos != null ? pos.z : 0.0;

		boolean reset = this.gauntlet$smoothedZoom < 0.0f
			|| camType != this.gauntlet$lastCameraType
			|| entityId != this.gauntlet$lastEntityId
			|| levelId != this.gauntlet$lastLevelId
			|| Math.abs(desiredDistance - this.gauntlet$lastDesiredZoom) > 0.01f;
		if (!reset) {
			double dx = px - this.gauntlet$lastX;
			double dy = py - this.gauntlet$lastY;
			double dz = pz - this.gauntlet$lastZ;
			if (dx * dx + dy * dy + dz * dz > CameraZoomSmoothing.MAX_TELEPORT_DIST_SQ) {
				reset = true;
			}
		}

		float result;
		if (reset) {
			result = clipped;
		} else {
			long elapsedNs = nowNs - this.gauntlet$lastZoomNs;
			boolean paused = minecraft.isPaused();
			float dtSec = !paused && elapsedNs > 0L ? elapsedNs * 1.0e-9f : 0.0f;
			result = CameraZoomSmoothing.step(this.gauntlet$smoothedZoom, clipped, dtSec);
		}
		this.gauntlet$smoothedZoom = result;
		this.gauntlet$lastDesiredZoom = desiredDistance;
		this.gauntlet$lastZoomNs = nowNs;
		this.gauntlet$lastEntityId = entityId;
		this.gauntlet$lastLevelId = levelId;
		this.gauntlet$lastCameraType = camType;
		this.gauntlet$lastX = px;
		this.gauntlet$lastY = py;
		this.gauntlet$lastZ = pz;
		return result;
	}
}
