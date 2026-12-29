package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.SectionSprites;
import com.vanadium.render.terrain.VisibleSpriteTracker;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Notes the animated textures of a section when it is built (see {@link VisibleSpriteTracker}). */
@Mixin(CompiledSectionMesh.class)
abstract class SectionSpritesMixin implements SectionSprites {
	@Unique private @Nullable Object vanadium$spriteAtlas;
	@Unique private int @Nullable [] vanadium$sprites;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void vanadium$findSprites(TranslucencyPointOfView view, SectionCompiler.Results results, CallbackInfo ci) {
		Object atlas = VisibleSpriteTracker.terrainAtlas();
		if (atlas == null) return;
		this.vanadium$sprites = VisibleSpriteTracker.find(atlas, results.renderedLayers);
		this.vanadium$spriteAtlas = atlas;
	}

	@Override
	public int @Nullable [] vanadium$sprites() {
		return this.vanadium$sprites;
	}

	@Override
	public @Nullable Object vanadium$spriteAtlas() {
		return this.vanadium$spriteAtlas;
	}
}
