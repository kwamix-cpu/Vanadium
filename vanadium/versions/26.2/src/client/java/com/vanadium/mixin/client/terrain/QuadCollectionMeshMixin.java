package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.MeshPart;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Keeps the flattened form of a model next to the model. */
@Mixin(QuadCollection.class)
public abstract class QuadCollectionMeshMixin implements MeshPart.Holder {
	@Unique private @Nullable MeshPart vanadium$meshPart;

	@Override
	public @Nullable MeshPart vanadium$meshPart() {
		return this.vanadium$meshPart;
	}

	@Override
	public void vanadium$meshPart(MeshPart part) {
		this.vanadium$meshPart = part;
	}
}
