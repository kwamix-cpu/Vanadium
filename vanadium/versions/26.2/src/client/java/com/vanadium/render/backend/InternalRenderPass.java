package com.vanadium.render.backend;

import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderPassBackend;
import java.util.function.Supplier;

/** Only for Vanadium draws which never publish or retain their pass after close. */
public interface InternalRenderPass {
	interface Label extends Supplier<String> {}

	boolean vanadium$reopen(RenderPassBackend backend, RenderPass.RenderArea area);
}
