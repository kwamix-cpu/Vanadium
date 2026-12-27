package com.vanadium.mixin.client.gui;

import com.vanadium.render.gui.KeptNames;
import net.minecraft.network.chat.MutableComponent;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Room for what {@link KeptNames} knows. Only the render thread uses it. */
@Mixin(MutableComponent.class)
abstract class ComponentKnownMixin implements KeptNames.Holder {
	@Unique private KeptNames.@Nullable Known vanadium$known;

	@Override
	public KeptNames.@Nullable Known vanadium$known() {
		return vanadium$known;
	}

	@Override
	public void vanadium$known(KeptNames.@Nullable Known known) {
		vanadium$known = known;
	}
}
