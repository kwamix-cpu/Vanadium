package com.vanadium.mixin.common;

import com.vanadium.engine.common.IdentifierStrings;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Shares equal namespaces and paths between identifiers. */
@Mixin(Identifier.class)
abstract class IdentifierStringsMixin {
	// The fields are final, so the arguments change instead of the assignments.
	@ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private static String vanadium$shareNamespace(String namespace) {
		return IdentifierStrings.share(namespace);
	}

	@ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true, ordinal = 1)
	private static String vanadium$sharePath(String path) {
		return IdentifierStrings.share(path);
	}
}
