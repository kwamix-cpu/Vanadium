package com.vanadium.mixin.client.backend;

import com.vanadium.render.backend.GlProgramBindings;
import com.mojang.blaze3d.opengl.GlProgram;
import com.mojang.blaze3d.opengl.Uniform;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep the binding plan and sampler assignments exactly as long as the linked program. */
@Mixin(GlProgram.class)
abstract class GlProgramSlotsMixin implements GlProgramBindings.Owner {
	@Unique private GlProgramBindings vanadium$plan;

	@Inject(method = "setupBindGroupLayouts", at = @At("RETURN"))
	private void vanadium$invalidatePlan(CallbackInfo ci) {
		vanadium$plan = null;
	}

	@Override
	public GlProgramBindings vanadium$bindings(Map<String, Uniform> uniforms) {
		GlProgramBindings plan = vanadium$plan;
		if (plan == null || plan.uniforms != uniforms || plan.all.size() != uniforms.size()) {
			vanadium$plan = plan = new GlProgramBindings(uniforms);
		}
		return plan;
	}
}
