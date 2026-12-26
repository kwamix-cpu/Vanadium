package com.vanadium.render.terrain;

/**
 * Duck interface mixed into {@code SectionCompiler.Results}; carries the animated sprite
 * ids gathered while compiling a section to the {@code CompiledSectionMesh} built from it.
 */
public interface CompileResultsSprites {
	int[] vanadium$animatedSprites();

	int vanadium$spriteGeneration();

	boolean vanadium$untrackedSprites();

	void vanadium$setSprites(int[] ids, int generation, boolean untracked);
}
