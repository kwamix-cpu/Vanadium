package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.SectionDirtyBitSink;
import com.vanadium.render.terrain.SectionDirtyStateBinding;
import com.vanadium.render.terrain.TerrainTopology;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Bumps {@link TerrainTopology#dirtySections()} and keeps {@code SectionUpdateTracker}'s
 * L1-resident dirty bitset synchronized whenever any {@code SectionDirtyState} changes state.
 */
@Mixin(targets = "net.minecraft.client.SectionUpdateTracker$SectionDirtyState")
abstract class SectionDirtyStateEpochMixin implements SectionDirtyStateBinding {
	@Shadow private boolean isDirty;

	@Unique private SectionDirtyBitSink vanadium$dirtySink;
	@Unique private int vanadium$dirtySlot = -1;

	@Override
	public void vanadium$bindDirtySink(SectionDirtyBitSink sink, int slot) {
		this.vanadium$dirtySink = sink;
		this.vanadium$dirtySlot = slot;
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$onCreateDirty(CallbackInfo ci) {
		if (this.isDirty) {
			TerrainTopology.bumpDirtySections();
		}
	}

	@Inject(method = "setDirty(Z)V", at = @At("TAIL"))
	private void vanadium$onSetDirty(boolean fromPlayer, CallbackInfo ci) {
		TerrainTopology.bumpDirtySections();
		SectionDirtyBitSink sink = this.vanadium$dirtySink;
		if (sink != null) {
			sink.vanadium$setSlotDirty(this.vanadium$dirtySlot, true);
		}
	}

	@Inject(method = "setNotDirty()V", at = @At("TAIL"))
	private void vanadium$onSetNotDirty(CallbackInfo ci) {
		SectionDirtyBitSink sink = this.vanadium$dirtySink;
		if (sink != null) {
			sink.vanadium$setSlotDirty(this.vanadium$dirtySlot, false);
		}
	}

	@Inject(method = "setSectionNode(J)V", at = @At("TAIL"))
	private void vanadium$onReassignNode(long sectionNode, CallbackInfo ci) {
		if (this.isDirty) {
			TerrainTopology.bumpDirtySections();
			SectionDirtyBitSink sink = this.vanadium$dirtySink;
			if (sink != null) {
				sink.vanadium$setSlotDirty(this.vanadium$dirtySlot, true);
			}
		}
	}
}
