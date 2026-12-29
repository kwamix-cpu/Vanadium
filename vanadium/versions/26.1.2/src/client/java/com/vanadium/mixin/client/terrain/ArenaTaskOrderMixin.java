package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.ArenaUploads;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(SectionRenderDispatcher.RenderSection.CompileTask.class)
abstract class ArenaTaskOrderMixin implements ArenaUploads.Ordered {
	@Unique private volatile int vanadium$order;
	@Unique private long vanadium$node;

	@Override
	public int vanadium$order() {
		return this.vanadium$order;
	}

	@Override
	public long vanadium$node() {
		return this.vanadium$node;
	}

	@Override
	public void vanadium$order(int order, long node) {
		this.vanadium$node = node;
		this.vanadium$order = order;
	}
}
