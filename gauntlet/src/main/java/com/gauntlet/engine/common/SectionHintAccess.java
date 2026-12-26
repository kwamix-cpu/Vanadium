package com.gauntlet.engine.common;

import com.gauntlet.core.terrain.SectionHints;
import net.minecraft.world.level.chunk.LevelChunkSection;

public interface SectionHintAccess {
	SectionHints.Slot gauntlet$hints(boolean create);
	final class Generation {
		private Generation() {}
		public static volatile long current;
	}

	static SectionHints get(LevelChunkSection section) {
		if (!(section instanceof SectionHintAccess access)) return null;
		SectionHints.Slot slot = access.gauntlet$hints(false);
		return slot == null ? null : slot.get(Generation.current);
	}

	static void invalidate(LevelChunkSection section) {
		if (section instanceof SectionHintAccess access) {
			var slot = access.gauntlet$hints(false);
			if (slot != null) slot.invalidate();
		}
	}
}
