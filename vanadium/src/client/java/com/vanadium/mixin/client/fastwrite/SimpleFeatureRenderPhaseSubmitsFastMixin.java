package com.vanadium.mixin.client.fastwrite;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.feature.submit.BatchableSubmit;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Eliminates per-frame {@code HashMap$ValueIterator} allocations in
 * {@code SimpleFeatureRenderPhase$FeatureSubmits.isEmpty()} and {@code clear()} (~14.5 MB / 8 s)
 * by tracking a dirty flag and a parallel key/list index alongside {@code batches}.
 * Shared across MC 26.2 and MC 26.3.
 */
@Mixin(targets = "net.minecraft.client.renderer.feature.phase.SimpleFeatureRenderPhase$FeatureSubmits")
abstract class SimpleFeatureRenderPhaseSubmitsFastMixin {
	@Shadow @Final private List<SubmitNode> unbatched;
	@Shadow @Final private Map<Object, List<SubmitNode>> batches;

	@Unique private boolean vanadium$hasBatched;
	@Unique private ArrayList<Object> vanadium$batchKeys;
	@Unique private ArrayList<List<SubmitNode>> vanadium$batchLists;

	/**
	 * @author Vanadium
	 * @reason Tracks batched writes in O(1) without computeIfAbsent lambda or HashMap$ValueIterator scans.
	 */
	@Overwrite
	public void add(SubmitNode submit) {
		Object key = submit instanceof BatchableSubmit batchable ? batchable.batchKey() : null;
		if (key == null) {
			this.unbatched.add(submit);
			return;
		}
		this.vanadium$hasBatched = true;
		List<SubmitNode> list = this.batches.get(key);
		if (list == null) {
			list = new ArrayList<>();
			this.batches.put(key, list);
			if (this.vanadium$batchKeys == null) {
				this.vanadium$batchKeys = new ArrayList<>(4);
				this.vanadium$batchLists = new ArrayList<>(4);
			}
			this.vanadium$batchKeys.add(key);
			this.vanadium$batchLists.add(list);
		}
		list.add(submit);
	}

	/**
	 * @author Vanadium
	 * @reason O(1) emptiness check avoiding HashMap$ValueIterator allocation on every feature type.
	 */
	@Overwrite
	public boolean isEmpty() {
		return !this.vanadium$hasBatched && this.unbatched.isEmpty();
	}

	/**
	 * @author Vanadium
	 * @reason Indexed clear preserving exact 1-frame empty-batch eviction without HashMap$ValueIterator.
	 */
	@Overwrite
	public void clear() {
		if (!this.unbatched.isEmpty()) {
			this.unbatched.clear();
		}
		this.vanadium$hasBatched = false;
		ArrayList<Object> keys = this.vanadium$batchKeys;
		if (keys == null || keys.isEmpty()) {
			if (!this.batches.isEmpty()) {
				this.batches.clear();
			}
			return;
		}
		ArrayList<List<SubmitNode>> lists = this.vanadium$batchLists;
		for (int i = keys.size() - 1; i >= 0; i--) {
			List<SubmitNode> list = lists.get(i);
			if (list.isEmpty()) {
				this.batches.remove(keys.get(i));
				int last = keys.size() - 1;
				if (i != last) {
					keys.set(i, keys.get(last));
					lists.set(i, lists.get(last));
				}
				keys.remove(last);
				lists.remove(last);
			} else {
				list.clear();
			}
		}
	}
}
