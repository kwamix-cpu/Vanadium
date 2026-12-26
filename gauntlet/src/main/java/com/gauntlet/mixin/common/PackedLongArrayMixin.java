package com.gauntlet.mixin.common;

import com.gauntlet.engine.chunk.SectionPaletteWriter;
import java.util.stream.LongStream;
import net.minecraft.nbt.NbtOps;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(NbtOps.class)
abstract class PackedLongArrayMixin {
	@Redirect(method = "createLongList(Ljava/util/stream/LongStream;)Lnet/minecraft/nbt/Tag;",
		at = @At(value = "INVOKE", target = "Ljava/util/stream/LongStream;toArray()[J"))
	private long[] gauntlet$takeFreshPacking(LongStream stream) {
		return SectionPaletteWriter.takePacked(stream);
	}
}
