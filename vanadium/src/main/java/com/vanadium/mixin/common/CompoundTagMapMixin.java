package com.vanadium.mixin.common;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** An open table holds saved data without one node object for each entry. */
@Mixin(CompoundTag.class)
abstract class CompoundTagMapMixin {
	@ModifyArg(method = "<init>()V", at = @At(value = "INVOKE", target = "Lnet/minecraft/nbt/CompoundTag;<init>(Ljava/util/Map;)V"))
	private static Map<String, Tag> vanadium$openTable(Map<String, Tag> tags) {
		return new Object2ObjectOpenHashMap<>(8);
	}
}
