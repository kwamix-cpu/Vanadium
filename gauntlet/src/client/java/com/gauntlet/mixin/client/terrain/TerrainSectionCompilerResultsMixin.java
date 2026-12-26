package com.gauntlet.mixin.client.terrain;

import com.gauntlet.render.terrain.CompileResultsLayout;
import com.gauntlet.render.terrain.CompileResultsSprites;
import com.gauntlet.render.terrain.SectionLayout;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Carries a compiled section's animated sprite ids and baked vertex layout from the compiler to its mesh. */
@Mixin(SectionCompiler.Results.class)
public abstract class TerrainSectionCompilerResultsMixin implements CompileResultsSprites, CompileResultsLayout {
	@Unique
	private static final int[] GAUNTLET$NO_SPRITES = new int[0];

	@Unique
	private int[] gauntlet$sprites = GAUNTLET$NO_SPRITES;
	@Unique
	private int gauntlet$generation = -1;
	@Unique
	private boolean gauntlet$untracked;
	@Unique
	private @Nullable SectionLayout gauntlet$layout;

	@Override
	public int[] gauntlet$animatedSprites() {
		return gauntlet$sprites;
	}

	@Override
	public int gauntlet$spriteGeneration() {
		return gauntlet$generation;
	}

	@Override
	public boolean gauntlet$untrackedSprites() {
		return gauntlet$untracked;
	}

	@Override
	public void gauntlet$setSprites(int[] ids, int generation, boolean untracked) {
		gauntlet$sprites = ids;
		gauntlet$generation = generation;
		gauntlet$untracked = untracked;
	}

	@Override
	public @Nullable SectionLayout gauntlet$layout() {
		return gauntlet$layout;
	}

	@Override
	public void gauntlet$setLayout(@Nullable SectionLayout layout) {
		gauntlet$layout = layout;
	}
}
