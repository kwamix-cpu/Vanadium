package com.vanadium.mixin.client.terrain;

import com.vanadium.render.terrain.CompileResultsLayout;
import com.vanadium.render.terrain.CompileResultsSprites;
import com.vanadium.render.terrain.SectionLayout;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Carries a compiled section's animated sprite ids and baked vertex layout from the compiler to its mesh. */
@Mixin(SectionCompiler.Results.class)
public abstract class TerrainSectionCompilerResultsMixin implements CompileResultsSprites, CompileResultsLayout {
	@Unique
	private static final int[] VANADIUM$NO_SPRITES = new int[0];

	@Unique
	private int[] vanadium$sprites = VANADIUM$NO_SPRITES;
	@Unique
	private int vanadium$generation = -1;
	@Unique
	private boolean vanadium$untracked;
	@Unique
	private @Nullable SectionLayout vanadium$layout;

	@Override
	public int[] vanadium$animatedSprites() {
		return vanadium$sprites;
	}

	@Override
	public int vanadium$spriteGeneration() {
		return vanadium$generation;
	}

	@Override
	public boolean vanadium$untrackedSprites() {
		return vanadium$untracked;
	}

	@Override
	public void vanadium$setSprites(int[] ids, int generation, boolean untracked) {
		vanadium$sprites = ids;
		vanadium$generation = generation;
		vanadium$untracked = untracked;
	}

	@Override
	public @Nullable SectionLayout vanadium$layout() {
		return vanadium$layout;
	}

	@Override
	public void vanadium$setLayout(@Nullable SectionLayout layout) {
		vanadium$layout = layout;
	}
}
