package com.vanadium.mixin.client.visuals;

import com.vanadium.core.visuals.EntityLightSmoothing;
import com.vanadium.render.culling.EntityOcclusionManager;
import com.vanadium.visuals.EntitySmoothLightAccess;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Zero-allocation temporal smoothing for entity packed light coordinates. Smooths block and sky
 * channels independently (~90 ms time constant) so mobs, dropped items, and first-person hands glide
 * through shadows and torchlight instead of popping on every block boundary.
 */
@Mixin(Entity.class)
public abstract class EntitySmoothLightMixin implements EntitySmoothLightAccess {
	// Render-thread 1-entry cache for exp(-dt / tau): all entities on the same frame share one dt.
	@Unique private static float vanadium$lastDtSec = -1.0f;
	@Unique private static float vanadium$lastAlpha;

	@Unique private float vanadium$smoothBlock = -1.0f;
	@Unique private float vanadium$smoothSky = -1.0f;
	@Unique private long vanadium$smoothLightNs;
	@Unique private double vanadium$smoothLightX;
	@Unique private double vanadium$smoothLightY;
	@Unique private double vanadium$smoothLightZ;
	@Unique private int vanadium$smoothLightLevelId;
	@Unique private int vanadium$smoothPacked;

	@Override
	public int vanadium$smoothLight(int targetPacked, long nowNs, double x, double y, double z, int levelId) {
		if (vanadium$smoothBlock >= 0.0f && levelId == vanadium$smoothLightLevelId) {
			if (nowNs == vanadium$smoothLightNs) {
				return vanadium$smoothPacked;
			}
			if (EntityOcclusionManager.isFramePaused()) {
				// Keep timestamp fresh across singleplayer pause so visualClockNs's 250 ms wall
				// fallback never causes a mid-transition light jump or snap while paused.
				vanadium$smoothLightNs = nowNs;
				return vanadium$smoothPacked;
			}
		}
		int targetBlock = LightCoordsUtil.smoothBlock(targetPacked);
		int targetSky = LightCoordsUtil.smoothSky(targetPacked);
		long elapsedNs = nowNs - vanadium$smoothLightNs;
		float dtSec = elapsedNs > 0L ? elapsedNs * 1.0e-9f : 0.0f;
		boolean snap = vanadium$smoothBlock < 0.0f
			|| (vanadium$smoothBlock == targetBlock && vanadium$smoothSky == targetSky)
			|| levelId != vanadium$smoothLightLevelId
			|| dtSec >= EntityLightSmoothing.MAX_DT_SECONDS;
		if (!snap) {
			double dx = x - vanadium$smoothLightX;
			double dy = y - vanadium$smoothLightY;
			double dz = z - vanadium$smoothLightZ;
			if (dx * dx + dy * dy + dz * dz > EntityLightSmoothing.MAX_TELEPORT_DIST_SQ) {
				snap = true;
			}
		}
		int packed;
		if (snap) {
			vanadium$smoothBlock = targetBlock;
			vanadium$smoothSky = targetSky;
			packed = targetPacked;
		} else {
			float alpha;
			if (dtSec == vanadium$lastDtSec) {
				alpha = vanadium$lastAlpha;
			} else {
				alpha = EntityLightSmoothing.alpha(dtSec);
				vanadium$lastDtSec = dtSec;
				vanadium$lastAlpha = alpha;
			}
			// Snap sudden large block-light jumps (e.g. catching fire or placing a torch right beside a mob).
			float nextBlock = Math.abs(targetBlock - vanadium$smoothBlock) >= EntityLightSmoothing.BLOCK_JUMP_SNAP
				? targetBlock
				: EntityLightSmoothing.stepWithAlpha(vanadium$smoothBlock, targetBlock, alpha);
			float nextSky = EntityLightSmoothing.stepWithAlpha(vanadium$smoothSky, targetSky, alpha);
			vanadium$smoothBlock = nextBlock;
			vanadium$smoothSky = nextSky;
			int b = Math.round(nextBlock);
			int s = Math.round(nextSky);
			packed = (b == targetBlock && s == targetSky) ? targetPacked : LightCoordsUtil.smoothPack(b, s);
		}
		vanadium$smoothLightNs = nowNs;
		vanadium$smoothLightX = x;
		vanadium$smoothLightY = y;
		vanadium$smoothLightZ = z;
		vanadium$smoothLightLevelId = levelId;
		vanadium$smoothPacked = packed;
		return packed;
	}
}
