package com.gauntlet.mixin.client.terrain;

import com.gauntlet.render.terrain.MeshPart;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Keeps the flattened form of a model next to the model. */
@Mixin(QuadCollection.class)
public abstract class QuadCollectionMeshMixin implements MeshPart.Holder {
	@Unique private @Nullable MeshPart gauntlet$meshPart;

	@Override
	public @Nullable MeshPart gauntlet$meshPart() {
		return this.gauntlet$meshPart;
	}

	@Override
	public void gauntlet$meshPart(MeshPart part) {
		this.gauntlet$meshPart = part;
	}
}
