package com.vanadium.mixin.client.fastwrite;

import it.unimi.dsi.fastutil.ints.Int2ObjectAVLTreeMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import net.minecraft.client.renderer.feature.phase.TranslucentFeatureRenderPhase;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Eliminates per-call capturing lambdas and per-frame {@link SubmitNodeCollection} churn in MC 26.3's
 * {@link SubmitNodeStorage}:
 * <ul>
 *   <li>{@link #order(int)} probes {@code get(order)} directly and pops from a bounded per-storage
 *       recycle pool instead of calling {@code computeIfAbsent} with a capturing lambda and
 *       allocating a fresh {@code SubmitNodeCollection} + 16 phase objects every frame.</li>
 *   <li>{@link #drainPhases(Consumer)} iterates without a capturing {@code Predicate} lambda or
 *       inner {@code allPhases()} iterator and recycles emptied collections back into the pool.</li>
 * </ul>
 */
@Mixin(value = SubmitNodeStorage.class, priority = 500)
abstract class SubmitNodeStorageFastMixin {
	@Unique private static final int VANADIUM$MAX_POOLED_COLLECTIONS = 8;

	@Shadow @Final private Int2ObjectAVLTreeMap<SubmitNodeCollection> submitsPerOrder;
	@Shadow @Final private TranslucentFeatureRenderPhase seeThrough;
	@Shadow private boolean useImprovedTransparency;

	@Unique private final SubmitNodeCollection[] vanadium$collectionPool =
		new SubmitNodeCollection[VANADIUM$MAX_POOLED_COLLECTIONS];
	@Unique private int vanadium$poolSize;

	@Inject(method = "setUseImprovedTransparency", at = @At("HEAD"))
	private void vanadium$clearPoolOnTransparencyChange(boolean value, CallbackInfo ci) {
		if (this.useImprovedTransparency != value && this.vanadium$poolSize > 0) {
			Arrays.fill(this.vanadium$collectionPool, 0, this.vanadium$poolSize, null);
			this.vanadium$poolSize = 0;
		}
	}

	/**
	 * @author Vanadium
	 * @reason Replaces {@code computeIfAbsent} with a zero-allocation {@code get}-then-recycle-or-new
	 *         lookup, eliminating capturing lambda and {@code SubmitNodeCollection} allocations.
	 */
	@Overwrite
	public SubmitNodeCollection order(int order) {
		SubmitNodeCollection existing = this.submitsPerOrder.get(order);
		if (existing != null) {
			return existing;
		}
		SubmitNodeCollection created;
		if (this.vanadium$poolSize > 0) {
			int idx = --this.vanadium$poolSize;
			created = this.vanadium$collectionPool[idx];
			this.vanadium$collectionPool[idx] = null;
		} else {
			created = new SubmitNodeCollection(this.useImprovedTransparency, this.seeThrough);
		}
		this.submitsPerOrder.put(order, created);
		return created;
	}

	/**
	 * @author Vanadium
	 * @reason Eliminates {@code removeIf} capturing {@code Predicate} lambda and inner phase-list
	 *         iterator allocations while recycling emptied {@code SubmitNodeCollection} instances
	 *         for subsequent frames.
	 */
	@Overwrite
	public void drainPhases(Consumer<FeatureRenderPhase<?>> consumer) {
		int size = this.submitsPerOrder.size();
		if (size == 1) {
			int key = this.submitsPerOrder.firstIntKey();
			SubmitNodeCollection collection = this.submitsPerOrder.get(key);
			if (vanadium$drainCollection(collection, consumer)) {
				this.submitsPerOrder.remove(key);
				if (this.vanadium$poolSize < VANADIUM$MAX_POOLED_COLLECTIONS) {
					this.vanadium$collectionPool[this.vanadium$poolSize++] = collection;
				}
			}
		} else if (size > 1) {
			ObjectIterator<SubmitNodeCollection> it = this.submitsPerOrder.values().iterator();
			while (it.hasNext()) {
				SubmitNodeCollection collection = it.next();
				if (vanadium$drainCollection(collection, consumer)) {
					it.remove();
					if (this.vanadium$poolSize < VANADIUM$MAX_POOLED_COLLECTIONS) {
						this.vanadium$collectionPool[this.vanadium$poolSize++] = collection;
					}
				}
			}
		}
		if (!this.seeThrough.isEmpty()) {
			consumer.accept(this.seeThrough);
		}
	}

	@Unique
	private static boolean vanadium$drainCollection(
		SubmitNodeCollection collection,
		Consumer<FeatureRenderPhase<?>> consumer
	) {
		List<FeatureRenderPhase<?>> phases = collection.allPhases();
		boolean allEmpty = true;
		for (int i = 0, n = phases.size(); i < n; i++) {
			FeatureRenderPhase<?> phase = phases.get(i);
			if (!phase.isEmpty()) {
				consumer.accept(phase);
				allEmpty = false;
			}
		}
		return allEmpty;
	}
}
