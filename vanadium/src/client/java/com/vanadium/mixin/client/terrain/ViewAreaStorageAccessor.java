package com.vanadium.mixin.client.terrain;

import net.minecraft.client.RotatingSectionStorage;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ViewArea.class)
public interface ViewAreaStorageAccessor {
	@Accessor("sections")
	RotatingSectionStorage<RenderSection> vanadium$sectionStorage();
}
