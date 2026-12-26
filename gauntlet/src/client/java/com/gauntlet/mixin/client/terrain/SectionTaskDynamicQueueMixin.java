package com.gauntlet.mixin.client.terrain;

import com.gauntlet.core.terrain.SectionTaskQueue;
import com.gauntlet.core.terrain.UploadPriority;
import com.gauntlet.render.terrain.SectionTaskState;
import com.gauntlet.render.terrain.TerrainUploadQueue;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection.SectionTask;
import net.minecraft.client.renderer.chunk.SectionTaskDynamicQueue;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;

@Mixin(SectionTaskDynamicQueue.class)
abstract class SectionTaskDynamicQueueMixin {
	@Unique private final SectionTaskQueue<SectionTask> gauntlet$queue = new SectionTaskQueue<>(new SectionTask[32]);
	@Unique private final UploadPriority gauntlet$priority = new UploadPriority();

	/** @author Gauntlet
	 * @reason Capture the origin before rotating storage can recycle the slot. */
	@Overwrite
	public synchronized void add(SectionTask task) {
		var origin = task.getRenderOrigin();
		gauntlet$queue.add(task, origin.getX(), origin.getY(), origin.getZ(), SectionPos.asLong(origin),
			task.isRecompile(), System.nanoTime());
	}

	/** @author Gauntlet
	 * @reason Rank using a single consistent camera snapshot. */
	@Overwrite
	public synchronized SectionTask poll(Vec3 camera) {
		if (gauntlet$queue.size() == 0) return null;
		TerrainUploadQueue.beginBuild(gauntlet$priority, camera);
		return gauntlet$queue.poll(gauntlet$priority, task -> task instanceof SectionTaskState state && state.gauntlet$inactive());
	}

	/** @author Gauntlet
	 * @reason The dense queue is authoritative. */
	@Overwrite
	public synchronized int size() { return gauntlet$queue.size(); }

	/** @author Gauntlet
	 * @reason Retire all remaining tasks through their original callbacks. */
	@Overwrite
	public synchronized void clear() { gauntlet$queue.clear(SectionTask::cancel); }
}
