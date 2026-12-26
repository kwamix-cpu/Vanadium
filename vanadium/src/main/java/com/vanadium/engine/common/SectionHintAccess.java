package com.vanadium.engine.common;

import com.vanadium.core.terrain.SectionHints;
import net.minecraft.world.level.chunk.LevelChunkSection;

public interface SectionHintAccess {
	SectionHints.Slot vanadium$hints(boolean create);
	final class Generation {
		private Generation() {}
		public static volatile long current;
	}

	static SectionHints get(LevelChunkSection section) {
		if (!(section instanceof SectionHintAccess access)) return null;
		SectionHints.Slot slot = access.vanadium$hints(false);
		return slot == null ? null : slot.get(Generation.current);
	}

	static void invalidate(LevelChunkSection section) {
		if (section instanceof SectionHintAccess access) {
			var slot = access.vanadium$hints(false);
			if (slot != null) slot.invalidate();
		}
	}
}
