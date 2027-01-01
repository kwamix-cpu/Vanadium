package com.vanadium.mixin.client.terrain;

import com.vanadium.core.terrain.SectionTaskQueue;
import com.vanadium.core.terrain.UploadPriority;
import com.vanadium.render.terrain.SectionTaskState;
import com.vanadium.render.terrain.TerrainUploadQueue;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection.SectionTask;
import net.minecraft.client.renderer.chunk.SectionTaskDynamicQueue;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = SectionTaskDynamicQueue.class, priority = 500)
abstract class SectionTaskDynamicQueueMixin {
	@Unique private final SectionTaskQueue<SectionTask> vanadium$queue = new SectionTaskQueue<>(new SectionTask[32]);
	@Unique private final UploadPriority vanadium$priority = new UploadPriority();

	/** @author Vanadium
	 * @reason Capture the origin before rotating storage can recycle the slot. */
	@Overwrite
	public synchronized void add(SectionTask task) {
		var origin = task.getRenderOrigin();
		vanadium$queue.add(task, origin.getX(), origin.getY(), origin.getZ(), SectionPos.asLong(origin),
			task.isRecompile(), System.nanoTime());
	}

	/** @author Vanadium
	 * @reason Rank using a single consistent camera snapshot. */
	@Overwrite
	public synchronized SectionTask poll(Vec3 camera) {
		if (vanadium$queue.size() == 0) return null;
		TerrainUploadQueue.beginBuild(vanadium$priority, camera);
		return vanadium$queue.poll(vanadium$priority, task -> task instanceof SectionTaskState state && state.vanadium$inactive());
	}

	/** @author Vanadium
	 * @reason The dense queue is authoritative. */
	@Overwrite
	public synchronized int size() { return vanadium$queue.size(); }

	/** @author Vanadium
	 * @reason Retire all remaining tasks through their original callbacks. */
	@Overwrite
	public synchronized void clear() { vanadium$queue.clear(SectionTask::cancel); }
}
