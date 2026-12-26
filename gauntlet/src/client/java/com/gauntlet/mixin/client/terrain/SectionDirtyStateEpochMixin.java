package com.gauntlet.mixin.client.terrain;

import com.gauntlet.render.terrain.SectionDirtyBitSink;
import com.gauntlet.render.terrain.SectionDirtyStateBinding;
import com.gauntlet.render.terrain.TerrainTopology;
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

	@Unique private SectionDirtyBitSink gauntlet$dirtySink;
	@Unique private int gauntlet$dirtySlot = -1;

	@Override
	public void gauntlet$bindDirtySink(SectionDirtyBitSink sink, int slot) {
		this.gauntlet$dirtySink = sink;
		this.gauntlet$dirtySlot = slot;
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void gauntlet$onCreateDirty(CallbackInfo ci) {
		if (this.isDirty) {
			TerrainTopology.bumpDirtySections();
		}
	}

	@Inject(method = "setDirty(Z)V", at = @At("TAIL"))
	private void gauntlet$onSetDirty(boolean fromPlayer, CallbackInfo ci) {
		TerrainTopology.bumpDirtySections();
		SectionDirtyBitSink sink = this.gauntlet$dirtySink;
		if (sink != null) {
			sink.gauntlet$setSlotDirty(this.gauntlet$dirtySlot, true);
		}
	}

	@Inject(method = "setNotDirty()V", at = @At("TAIL"))
	private void gauntlet$onSetNotDirty(CallbackInfo ci) {
		SectionDirtyBitSink sink = this.gauntlet$dirtySink;
		if (sink != null) {
			sink.gauntlet$setSlotDirty(this.gauntlet$dirtySlot, false);
		}
	}

	@Inject(method = "setSectionNode(J)V", at = @At("TAIL"))
	private void gauntlet$onReassignNode(long sectionNode, CallbackInfo ci) {
		if (this.isDirty) {
			TerrainTopology.bumpDirtySections();
			SectionDirtyBitSink sink = this.gauntlet$dirtySink;
			if (sink != null) {
				sink.gauntlet$setSlotDirty(this.gauntlet$dirtySlot, true);
			}
		}
	}
}
