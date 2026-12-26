package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.KeptNames;
import net.minecraft.world.entity.Entity;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Room for the name {@link KeptNames} got from this entity. Only the render thread uses it. */
@Mixin(Entity.class)
abstract class EntityNamedMixin implements KeptNames.Named {
	@Unique private KeptNames.@Nullable Known vanadium$name;

	@Override
	public KeptNames.@Nullable Known vanadium$name() {
		return vanadium$name;
	}

	@Override
	public void vanadium$name(KeptNames.@Nullable Known name) {
		vanadium$name = name;
	}
}
