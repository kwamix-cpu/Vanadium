package com.gauntlet.render.terrain;

/**
 * Duck interface mixed into {@code SectionCompiler.Results}; carries the animated sprite
 * ids gathered while compiling a section to the {@code CompiledSectionMesh} built from it.
 */
public interface CompileResultsSprites {
	int[] gauntlet$animatedSprites();

	int gauntlet$spriteGeneration();

	boolean gauntlet$untrackedSprites();

	void gauntlet$setSprites(int[] ids, int generation, boolean untracked);
}
