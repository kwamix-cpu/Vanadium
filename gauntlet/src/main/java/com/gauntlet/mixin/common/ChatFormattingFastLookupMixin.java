package com.gauntlet.mixin.common;

import com.gauntlet.engine.text.ChatFormattingLookup;
import net.minecraft.ChatFormatting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Replaces {@link ChatFormatting#getByCode(char)}'s per-call {@code values()} array clone with an
 * O(1) static ASCII table lookup.
 */
@Mixin(ChatFormatting.class)
abstract class ChatFormattingFastLookupMixin {
	/**
	 * @author Gauntlet
	 * @reason Avoid cloning ChatFormatting.values() on every legacy § code lookup.
	 */
	@Overwrite
	public static ChatFormatting getByCode(char code) {
		return ChatFormattingLookup.getByCode(code);
	}
}
