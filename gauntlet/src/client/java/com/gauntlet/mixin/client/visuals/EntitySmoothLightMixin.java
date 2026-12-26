package com.gauntlet.mixin.client.visuals;

import com.gauntlet.core.visuals.EntityLightSmoothing;
import com.gauntlet.render.culling.EntityOcclusionManager;
import com.gauntlet.visuals.EntitySmoothLightAccess;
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
	@Unique private static float gauntlet$lastDtSec = -1.0f;
	@Unique private static float gauntlet$lastAlpha;

	@Unique private float gauntlet$smoothBlock = -1.0f;
	@Unique private float gauntlet$smoothSky = -1.0f;
	@Unique private long gauntlet$smoothLightNs;
	@Unique private double gauntlet$smoothLightX;
	@Unique private double gauntlet$smoothLightY;
	@Unique private double gauntlet$smoothLightZ;
	@Unique private int gauntlet$smoothLightLevelId;
	@Unique private int gauntlet$smoothPacked;

	@Override
	public int gauntlet$smoothLight(int targetPacked, long nowNs, double x, double y, double z, int levelId) {
		if (gauntlet$smoothBlock >= 0.0f && levelId == gauntlet$smoothLightLevelId) {
			if (nowNs == gauntlet$smoothLightNs) {
				return gauntlet$smoothPacked;
			}
			if (EntityOcclusionManager.isFramePaused()) {
				// Keep timestamp fresh across singleplayer pause so visualClockNs's 250 ms wall
				// fallback never causes a mid-transition light jump or snap while paused.
				gauntlet$smoothLightNs = nowNs;
				return gauntlet$smoothPacked;
			}
		}
		int targetBlock = LightCoordsUtil.smoothBlock(targetPacked);
		int targetSky = LightCoordsUtil.smoothSky(targetPacked);
		long elapsedNs = nowNs - gauntlet$smoothLightNs;
		float dtSec = elapsedNs > 0L ? elapsedNs * 1.0e-9f : 0.0f;
		boolean snap = gauntlet$smoothBlock < 0.0f
			|| (gauntlet$smoothBlock == targetBlock && gauntlet$smoothSky == targetSky)
			|| levelId != gauntlet$smoothLightLevelId
			|| dtSec >= EntityLightSmoothing.MAX_DT_SECONDS;
		if (!snap) {
			double dx = x - gauntlet$smoothLightX;
			double dy = y - gauntlet$smoothLightY;
			double dz = z - gauntlet$smoothLightZ;
			if (dx * dx + dy * dy + dz * dz > EntityLightSmoothing.MAX_TELEPORT_DIST_SQ) {
				snap = true;
			}
		}
		int packed;
		if (snap) {
			gauntlet$smoothBlock = targetBlock;
			gauntlet$smoothSky = targetSky;
			packed = targetPacked;
		} else {
			float alpha;
			if (dtSec == gauntlet$lastDtSec) {
				alpha = gauntlet$lastAlpha;
			} else {
				alpha = EntityLightSmoothing.alpha(dtSec);
				gauntlet$lastDtSec = dtSec;
				gauntlet$lastAlpha = alpha;
			}
			// Snap sudden large block-light jumps (e.g. catching fire or placing a torch right beside a mob).
			float nextBlock = Math.abs(targetBlock - gauntlet$smoothBlock) >= EntityLightSmoothing.BLOCK_JUMP_SNAP
				? targetBlock
				: EntityLightSmoothing.stepWithAlpha(gauntlet$smoothBlock, targetBlock, alpha);
			float nextSky = EntityLightSmoothing.stepWithAlpha(gauntlet$smoothSky, targetSky, alpha);
			gauntlet$smoothBlock = nextBlock;
			gauntlet$smoothSky = nextSky;
			int b = Math.round(nextBlock);
			int s = Math.round(nextSky);
			packed = (b == targetBlock && s == targetSky) ? targetPacked : LightCoordsUtil.smoothPack(b, s);
		}
		gauntlet$smoothLightNs = nowNs;
		gauntlet$smoothLightX = x;
		gauntlet$smoothLightY = y;
		gauntlet$smoothLightZ = z;
		gauntlet$smoothLightLevelId = levelId;
		gauntlet$smoothPacked = packed;
		return packed;
	}
}
