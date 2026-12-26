package com.gauntlet.render.backend;

import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderPassBackend;
import java.util.function.Supplier;

/** Only for Gauntlet draws which never publish or retain their pass after close. */
public interface InternalRenderPass {
	interface Label extends Supplier<String> {}

	boolean gauntlet$reopen(RenderPassBackend backend, RenderPass.RenderArea area);
}
